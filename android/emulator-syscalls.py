"""Build the x86_64 emulator engine against a patched copy of modernc.org/libc.

Android's seccomp filter kills an app process that makes the old x86_64 path
syscalls (open, stat, lstat, access, ...), but modernc.org/libc on linux/amd64
uses them. arm64 (the real phone) has no such syscalls, so only the emulator
build needs this: it rewrites each one to its *at equivalent inside libc's
syscall wrappers, at build time; the repository's go.mod is not changed.

Usage: python3 emulator-syscalls.py <libc dir> <repo go.mod> <out dir>  -> prints the go.mod to build with
(Go refuses overlays inside its module cache, so libc is copied, patched and
swapped in by a temporary go.mod with a replace line.)
"""
import os
import shutil
import re
import sys

libc, gomod, out = sys.argv[1], sys.argv[2], sys.argv[3]

copy = os.path.join(out, "libc")
shutil.copytree(libc, copy)
for root, dirs, files in os.walk(copy):
    for x in dirs + files:
        os.chmod(os.path.join(root, x), 0o755)
src = os.path.join(copy, "syscall_musl.go")
text = open(src, encoding="utf-8").read()

helper = '''
// legacyAt maps the x86_64 path syscalls Android forbids to their *at forms.
func legacyAt(n long, a [6]long) (long, [6]long) {
	const cwd = -100 // AT_FDCWD
	switch n {
	case 2: // open(path, flags, mode)
		return 257, [6]long{cwd, a[0], a[1], a[2]}
	case 4: // stat(path, buf)
		return 262, [6]long{cwd, a[0], a[1], 0}
	case 6: // lstat(path, buf)
		return 262, [6]long{cwd, a[0], a[1], 0x100}
	case 21: // access(path, mode)
		return 269, [6]long{cwd, a[0], a[1]}
	case 82: // rename(old, new)
		return 264, [6]long{cwd, a[0], cwd, a[1]}
	case 83: // mkdir(path, mode)
		return 258, [6]long{cwd, a[0], a[1]}
	case 84: // rmdir(path)
		return 263, [6]long{cwd, a[0], 0x200}
	case 86: // link(old, new)
		return 265, [6]long{cwd, a[0], cwd, a[1], 0}
	case 87: // unlink(path)
		return 263, [6]long{cwd, a[0], 0}
	case 88: // symlink(target, path)
		return 266, [6]long{a[0], cwd, a[1]}
	case 89: // readlink(path, buf, size)
		return 267, [6]long{cwd, a[0], a[1], a[2]}
	case 90: // chmod(path, mode)
		return 268, [6]long{cwd, a[0], a[1]}
	case 92: // chown(path, uid, gid)
		return 260, [6]long{cwd, a[0], a[1], a[2], 0}
	case 22: // pipe(fds)
		return 293, [6]long{a[0], 0}
	}
	return n, a
}
'''

count = 0


def patch(m):
    global count
    count += 1
    name, params = m.group(1), m.group(2)
    args = [p.strip() for p in params.split(",")[1:]]  # after tls *TLS
    names = [a.split()[0] for a in ", ".join(args).replace(" long", "").split(",")]
    names = [x.strip() for x in names if x.strip()]
    nargs = [x for x in names if x != "n"]
    arr = "[6]long{" + ", ".join(nargs) + "}"
    # A rewritten call may need more arguments than the wrapper takes
    # (stat has 2, newfstatat 4), so it is issued here with all six.
    return (f"func {name}({params}) long {{\n"
            f"\tif nn, la := legacyAt(n, {arr}); nn != n {{\n"
            f"\t\tr1, _, err := unix.Syscall6(uintptr(nn), uintptr(la[0]), uintptr(la[1]), uintptr(la[2]), uintptr(la[3]), uintptr(la[4]), uintptr(la[5]))\n"
            f"\t\tif err != 0 {{\n\t\t\treturn long(-err)\n\t\t}}\n\t\treturn long(r1)\n\t}}\n")


text = re.sub(r"func (X__syscall[1-6]|___syscall_cp)\((tls \*TLS, [^)]*)\) long \{\n", patch, text)
if count != 7:
    sys.exit(f"expected to patch 7 syscall wrappers, patched {count}: libc changed, update this script")
text += helper

open(src, "w", encoding="utf-8", newline="\n").write(text)
mod = os.path.join(out, "go.mod")
with open(mod, "w", encoding="utf-8", newline="\n") as f:
    f.write(open(gomod, encoding="utf-8").read())
    f.write("\nreplace modernc.org/libc => " + copy.replace("\\", "/") + "\n")
shutil.copy(os.path.join(os.path.dirname(gomod), "go.sum"), os.path.join(out, "go.sum"))
print(mod)
