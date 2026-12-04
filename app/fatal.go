package main

import "log"

// fatal logs v and stops the engine (fork): the program exits, except on Android, where the engine
// runs inside the app and engine_android.go makes it end only the engine's goroutine.
var fatal = func(l *log.Logger, v ...any) { l.Fatalln(v...) }
