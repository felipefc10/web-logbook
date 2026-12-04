//go:build android

// Fork: on Android the engine is a shared library that the app loads, not a program it runs.
// Play Protect blocks apps that ship an executable named like a library and start it as a child
// process, so the app calls nativeStart and the server runs on a thread of the app's own process.
package main

/*
#include <jni.h>
#include <stdlib.h>
#include <string.h>

static inline char* engineString(JNIEnv* env, jstring s) {
	const char* c = (*env)->GetStringUTFChars(env, s, NULL);
	char* out = strdup(c);
	(*env)->ReleaseStringUTFChars(env, s, c);
	return out;
}
*/
import "C"

import (
	"log"
	"os"
	"runtime"
	"strings"
	"sync"
	"sync/atomic"
	"unsafe"
)

var (
	engineStart   sync.Once
	engineStopped atomic.Bool
)

// An error must not close the app the engine runs in: fatal logs it and ends only the engine.
func init() {
	fatal = func(l *log.Logger, v ...any) {
		l.Println(v...)
		runtime.Goexit()
	}
}

func engineString(env *C.JNIEnv, s C.jstring) string {
	c := C.engineString(env, s)
	defer C.free(unsafe.Pointer(c))
	return C.GoString(c)
}

// Java_pt_felipe_logbook_engine_Engine_nativeStart is Engine.nativeStart(dir, args) in the app:
// it starts the server once per process, in dir, with the command line flags in args (separated
// by U+001F). The app then waits for the API to answer.
//
//export Java_pt_felipe_logbook_engine_Engine_nativeStart
func Java_pt_felipe_logbook_engine_Engine_nativeStart(env *C.JNIEnv, _ C.jobject, dir C.jstring, args C.jstring) {
	d, a := engineString(env, dir), engineString(env, args)
	engineStart.Do(func() {
		if err := os.Chdir(d); err != nil {
			engineStopped.Store(true)
			return
		}
		os.Args = append([]string{"webengine"}, strings.Split(a, "\x1f")...)
		go func() {
			defer engineStopped.Store(true)
			main()
		}()
	})
}

// Java_pt_felipe_logbook_engine_Engine_nativeStopped is Engine.nativeStopped() in the app: whether
// the engine has ended. It starts once per process, so after that only a new app process retries.
//
//export Java_pt_felipe_logbook_engine_Engine_nativeStopped
func Java_pt_felipe_logbook_engine_Engine_nativeStopped(env *C.JNIEnv, obj C.jobject) C.jboolean { // named: cgo rejects two "_" parameters
	if engineStopped.Load() {
		return C.JNI_TRUE
	}
	return C.JNI_FALSE
}
