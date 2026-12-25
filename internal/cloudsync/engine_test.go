package cloudsync

import (
	"context"
	"crypto/tls"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"path/filepath"
	"sync/atomic"
	"testing"
	"time"

	"github.com/vsimakhin/web-logbook/internal/driver"
)

// sleepyProxy forwards to addr. After sleep its open connections stay silent, as they do on a phone
// that slept or changed network; new ones work.
func sleepyProxy(t *testing.T, addr string) (string, func()) {
	t.Helper()
	l, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { l.Close() })
	var slept atomic.Int32
	forward := func(dst, src net.Conn) {
		born := slept.Load()
		buf := make([]byte, 32<<10)
		for {
			n, err := src.Read(buf)
			if err != nil {
				return
			}
			if slept.Load() == born {
				dst.Write(buf[:n])
			}
		}
	}
	go func() {
		for {
			in, err := l.Accept()
			if err != nil {
				return
			}
			out, err := net.Dial("tcp", addr)
			if err != nil {
				return
			}
			t.Cleanup(func() { in.Close(); out.Close() })
			go forward(in, out)
			go forward(out, in)
		}
	}()
	return "https://" + l.Addr().String(), func() { slept.Add(1) }
}

// Coming back on screen must not wait for a connection that died while the phone slept, whether it
// was idle or in the middle of a sync. Over HTTP/2, as with Firestore.
func TestReturnOnScreenLeavesDeadConnections(t *testing.T) {
	hold := make(chan struct{}, 1) // one token: the next request gets no answer
	held := make(chan struct{})
	srv := httptest.NewUnstartedServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		io.Copy(io.Discard, r.Body)
		if r.ProtoMajor != 2 {
			t.Errorf("request over %s, want HTTP/2", r.Proto)
		}
		select {
		case <-hold:
			held <- struct{}{}
			<-r.Context().Done()
		default:
			w.Write([]byte("[]"))
		}
	}))
	srv.EnableHTTP2 = true
	srv.StartTLS()
	t.Cleanup(srv.Close) // after the proxy's connections, which its requests wait for
	url, sleep := sleepyProxy(t, srv.Listener.Addr().String())

	path := filepath.Join(t.TempDir(), "web-logbook.sql")
	db, err := driver.OpenDB("sqlite", path)
	if err != nil {
		t.Fatal(err)
	}
	defer db.Close()
	ctx := context.Background()
	e, err := New(ctx, db, path+".sync-account.json", Config{FirestoreURL: url}, t.Logf, nil)
	if err != nil {
		t.Fatal(err)
	}
	e.conns.Load().TLSClientConfig = &tls.Config{InsecureSkipVerify: true}
	e.ts = ownerToken{}
	e.id.UID = "uid"
	// Nothing to send, the server above only answers reads.
	if _, err := db.Exec(`UPDATE cloudsync_state SET joined = 1; DELETE FROM cloudsync_outbox`); err != nil {
		t.Fatal(err)
	}
	comeBack := func(when string) {
		t.Helper()
		start := time.Now()
		e.Reconnect()
		if err := e.Sync(ctx); err != nil {
			t.Fatalf("%s: %v", when, err)
		}
		if d := time.Since(start); d > 5*time.Second {
			t.Errorf("%s: the sync took %v", when, d)
		}
	}

	comeBack("first start")
	sleep()
	comeBack("idle connection dead")

	hold <- struct{}{}
	go e.Sync(ctx)
	<-held
	sleep()
	comeBack("connection dead in the middle of a sync")
}
