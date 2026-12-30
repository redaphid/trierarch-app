#!/bin/bash
# Runs a guest under Burrow with the bindings native/src/proot/args.rs gives it,
# and checks what a wren session stands on. Needs an arm64 Linux host.
#   sudo tests/burrow/run.sh BURROW ROOTFS     (as root only to build ROOTFS;
#                                               the guest runs as $SUDO_USER)
# ROOTFS: a Debian/Ubuntu tree with dbus, openssh-server and python3.
set -euo pipefail
burrow=$(realpath "$1") rootfs=$(realpath "$2")
user=${SUDO_USER:?run with sudo from an ordinary user}
here=$(dirname "$(realpath "$0")")
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

# What Trierarch's rootfs import leaves for PRoot.
mkdir -p "$rootfs/sys/.empty" "$rootfs/data/user/0/app.trierarch/files/rootfs" "$rootfs/run/sshd"
echo 40 >"$rootfs/proc/.sysctl_entry_cap_last_cap"
echo 4096 >"$rootfs/proc/.sysctl_inotify_max_user_watches"

# The rootfs moved after PRoot wrote its hard links: their old address is a
# room that no longer exists, and one symlink forwards the mail.
old=/data/user/0/app.trierarch/files/rootfs/arch
ln -sfn / "$rootfs$old"
printf '#!/bin/sh\necho still here\n' >"$rootfs/usr/bin/.l2s.keepsake0001.0002"
chmod 755 "$rootfs/usr/bin/.l2s.keepsake0001.0002"
ln -sfn "$old/usr/bin/.l2s.keepsake0001.0002" "$rootfs/usr/bin/.l2s.keepsake0001"
ln -sfn "$old/usr/bin/.l2s.keepsake0001" "$rootfs/usr/bin/keepsake"

ssh-keygen -q -t ed25519 -N '' -f "$work/key"
install -d -m 700 "$rootfs/root/.ssh"
install -m 600 "$work/key.pub" "$rootfs/root/.ssh/authorized_keys"
printf 'Port 8022\nListenAddress 127.0.0.1\nUsePAM no\nPasswordAuthentication no\nPidFile none\n' \
    >"$rootfs/etc/ssh/sshd_wren"
chroot "$rootfs" ssh-keygen -A >/dev/null
cp "$here/refuse-termios2.py" "$work/"
chown -hR "$user" "$rootfs" "$work"

args=(-r "$rootfs" -b /dev -b /proc -b /sys -b "$rootfs/tmp:/dev/shm"
    -b /dev/urandom:/dev/random -b /proc/self/fd:/dev/fd
    -b /proc/self/fd/0:/dev/stdin -b /proc/self/fd/1:/dev/stdout -b /proc/self/fd/2:/dev/stderr
    -b "$rootfs/proc/.sysctl_entry_cap_last_cap:/proc/sys/kernel/cap_last_cap"
    -b "$rootfs/proc/.sysctl_inotify_max_user_watches:/proc/sys/fs/inotify/max_user_watches"
    -b "$rootfs/sys/.empty:/sys/fs/selinux" --)
guest() {
    timeout "${limit:-60}" sudo -u "$user" env -i HOME=/root PATH=/usr/sbin:/usr/bin:/sbin:/bin TMPDIR=/tmp \
        ${before[@]+"${before[@]}"} "$burrow" "${args[@]}" "$@"
}
failed=0
check() { # check NAME EXPECTED COMMAND...
    local name=$1 want=$2 got; shift 2
    got=$("$@" 2>&1) || true
    if [ "$got" = "$want" ]; then echo "ok   $name"
    else echo "FAIL $name: wanted '$want', got '$got'"; failed=1; fi
}

check "fake root" 0 guest /usr/bin/id -u
check "PRoot's old hard links resolve" "still here" guest /usr/bin/keepsake
check "new hard links" same guest /bin/sh -c 'cd /tmp; echo a >l1; ln -f l1 l2; echo b >>l2; cmp l1 l2 && echo same; rm l1 l2'
check "/dev/stdin and /dev/fd" hello guest /bin/sh -c 'echo hello | cat /dev/stdin | cat /dev/fd/0'
check "made-up /proc" ok guest /bin/sh -c 'grep -q ^cpu /proc/stat && cat /proc/uptime >/dev/null && echo ok'
check "shared memory and socket fds" ok guest /usr/bin/python3 -c '
import mmap, os, socket
from multiprocessing import shared_memory
s = shared_memory.SharedMemory(create=True, size=4096); s.close(); s.unlink()
fd = os.memfd_create("wl_shm"); os.ftruncate(fd, 4096)
a, b = socket.socketpair(socket.AF_UNIX); socket.send_fds(a, [b"x"], [fd])
_, fds, _, _ = socket.recv_fds(b, 1, 1); mmap.mmap(fds[0], 4096)[0:2] = b"ok"
print(mmap.mmap(fd, 4096)[0:2].decode())'
check "session bus" ok guest /bin/sh -c \
    'dbus-run-session -- dbus-send --session --print-reply --dest=org.freedesktop.DBus / org.freedesktop.DBus.GetId >/dev/null && echo ok'
# As on Android, where glibc 2.42 and later finds no terminal without this.
before=(/usr/bin/python3 "$work/refuse-termios2.py")
check "termios2 where it is refused" "ok" guest /usr/bin/python3 -c '
import fcntl, os, struct
m, s = os.openpty()
GET2, SET2, ECHO = 0x802c542a, (0x402c542b, 0x402c542c, 0x402c542d), 8
def get():
    b = bytearray(44); fcntl.ioctl(s, GET2, b); return b
for request in SET2:
    b = get(); old = b[12]; b[12] ^= ECHO; fcntl.ioctl(s, request, b)
    assert get()[12] == old ^ ECHO, hex(request)
assert struct.unpack("2I", get()[36:]) == (38400, 38400), get()
print("ok")'
before=()
status() { "$@"; echo $?; }
check "exit status" 7 status guest /bin/sh -c 'exit 7'

# The way back in, and the way out: SIGTERM to Burrow is what closing a
# session sends, and what wren-power sends.
limit=300 guest /usr/sbin/sshd -D -e -f /etc/ssh/sshd_wren 2>"$work/sshd.log" &
for _ in $(seq 50); do ss -ltn | grep -q 127.0.0.1:8022 && break; sleep 0.2; done
check "ssh login" root timeout 30 ssh -p 8022 -i "$work/key" -o BatchMode=yes -o StrictHostKeyChecking=no \
    -o UserKnownHostsFile=/dev/null -o LogLevel=ERROR root@127.0.0.1 id -un
[ $failed = 0 ] || cat "$work/sshd.log"
pid=$(pgrep -u "$user" -o -f "^$burrow -r")
kill -TERM "$pid"; sleep 2
check "SIGTERM ends every guest process" "" bash -c 'ss -ltnH | grep 127.0.0.1:8022'
exit $failed
