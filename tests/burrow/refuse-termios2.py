# refuse-termios2.py COMMAND...: runs it with TCGETS2 and TCSETS*2 answered by
# EACCES, as Android's SELinux does on an app's terminals.
import ctypes, os, struct, sys

LD, JEQ, RET = 0x20, 0x15, 0x06
IOCTL, ALLOW, EACCES = 29, 0x7FFF0000, 0x00050000 | 13
f = [(LD, 0, 0, 0), (JEQ, 0, 5, IOCTL), (LD, 0, 0, 24),
     (JEQ, 4, 0, 0x802C542A), (JEQ, 3, 0, 0x402C542B), (JEQ, 2, 0, 0x402C542C), (JEQ, 1, 0, 0x402C542D),
     (RET, 0, 0, ALLOW), (RET, 0, 0, EACCES)]
code = ctypes.create_string_buffer(b"".join(struct.pack("HBBI", *i) for i in f))
prog = ctypes.create_string_buffer(struct.pack("HP", len(f), ctypes.addressof(code)))
prctl = ctypes.CDLL(None, use_errno=True).prctl
prctl.argtypes = [ctypes.c_int] + [ctypes.c_ulong] * 4
for args in (38, 1, 0, 0, 0), (22, 2, ctypes.addressof(prog), 0, 0):  # NO_NEW_PRIVS, SECCOMP
    if prctl(*args) != 0:
        sys.exit("prctl: " + os.strerror(ctypes.get_errno()))
os.execv(sys.argv[1], sys.argv[1:])
