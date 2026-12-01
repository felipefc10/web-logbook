package cloudsync

import (
	"context"

	"modernc.org/sqlite"
)

// The sync writes from a background goroutine while the UI writes through its
// own pooled connections. Without a busy timeout SQLite fails the second
// writer at once with "database is locked"; with it, the writer waits.
func init() {
	sqlite.RegisterConnectionHook(func(conn sqlite.ExecQuerierContext, _ string) error {
		_, err := conn.ExecContext(context.Background(), "PRAGMA busy_timeout = 15000", nil)
		return err
	})
}
