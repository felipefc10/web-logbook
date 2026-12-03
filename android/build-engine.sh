#!/usr/bin/env bash
# Builds the logbook engine (the Go server in this repository) for Android and
# a first-run database that already holds the airport list.
# Needs Go, the Android NDK (ANDROID_NDK_HOME) and the web UI built (app/ui/dist).
set -euo pipefail
cd "$(dirname "$0")/.."

NDK="${ANDROID_NDK_HOME:?set ANDROID_NDK_HOME}"
case "$(uname -s)" in
  Linux*) HOST=linux-x86_64; EXT="" ;;
  Darwin*) HOST=darwin-x86_64; EXT="" ;;
  *) HOST=windows-x86_64; EXT=".cmd" ;;
esac
BIN="$NDK/toolchains/llvm/prebuilt/$HOST/bin"
OUT=android/app/src/main/jniLibs

build() { # abi goarch clang-prefix [extra go flags]
  mkdir -p "$OUT/$1"
  CGO_ENABLED=1 GOOS=android GOARCH="$2" CC="$BIN/$3-linux-android26-clang$EXT" \
    go build -buildmode=c-shared -trimpath -ldflags="-s -w" ${4:-} -o "$OUT/$1/libwebengine.so" ./app
  rm -f "$OUT/$1/libwebengine.h" # the C header c-shared writes; the app needs only the library
}
# ABIS picks what to build: the phone (arm64-v8a) and, for the emulator, x86_64.
# Release builds use ABIS=arm64-v8a so the APK carries no emulator engine.
ABIS="${ABIS:-arm64-v8a x86_64}"
case " $ABIS " in *" arm64-v8a "*) build arm64-v8a arm64 aarch64 ;; esac
case " $ABIS " in *" x86_64 "*)
  # The x86_64 build is for the emulator only; see emulator-syscalls.py.
  LIBC=$(go list -m -f '{{.Dir}}' modernc.org/libc)
  PY=$(command -v python3 || command -v python)
  MODFILE=$("$PY" android/emulator-syscalls.py "$LIBC" "$PWD/go.mod" "$(mktemp -d)")
  build x86_64 amd64 x86_64 "-modfile=$MODFILE"
  ;;
esac

# Seed database: start the engine once on this machine so it downloads the
# airports, then keep the file. No sync settings, so it carries no account.
SEED=android/app/src/main/assets/seed.sql
mkdir -p "$(dirname "$SEED")"
if [ ! -f "$SEED" ]; then
  TMP=$(mktemp -d)
  go build -o "$TMP/engine$([ "$HOST" = windows-x86_64 ] && echo .exe)" ./app
  (cd "$TMP" && ./engine* -dsn seed.sql -url 127.0.0.1 -port 4977 > out.log 2>&1 &)
  for _ in $(seq 1 120); do
    grep -q "is ready on" "$TMP/out.log" 2>/dev/null && break
    sleep 1
  done
  grep -q "is ready on" "$TMP/out.log" || { cat "$TMP/out.log"; exit 1; }
  curl -s -o /dev/null http://127.0.0.1:4977/api/version
  pkill -f "engine.*-port 4977" 2>/dev/null || taskkill //F //IM engine.exe >/dev/null 2>&1 || true
  sleep 1
  cp "$TMP/seed.sql" "$SEED"
  rm -rf "$TMP"
fi
ls -la "$OUT"/*/libwebengine.so "$SEED"
