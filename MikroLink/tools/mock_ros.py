import socket, threading, hashlib, sys, os
MODE = sys.argv[1]  # modern | legacy
PORT = int(sys.argv[2])
USER, PASS = "admin", "secret123"
CHAL = os.urandom(16)

def enc_len(n):
    if n < 0x80: return bytes([n])
    if n < 0x4000: return (n | 0x8000).to_bytes(2, "big")
    if n < 0x200000: return (n | 0xC00000).to_bytes(3, "big")
    return (n | 0xE0000000).to_bytes(4, "big")

def word(s): b = s.encode(); return enc_len(len(b)) + b
def sentence(*ws): return b"".join(word(w) for w in ws) + word("")

def recv_exact(c, n):
    d = b""
    while len(d) < n:
        x = c.recv(n - len(d))
        if not x: raise EOFError
        d += x
    return d

def read_len(c):
    b = recv_exact(c, 1)[0]
    if b & 0x80 == 0: return b
    if b & 0xC0 == 0x80: return ((b & 0x3F) << 8) | recv_exact(c, 1)[0]
    if b & 0xE0 == 0xC0:
        r = recv_exact(c, 2); return ((b & 0x1F) << 16) | (r[0] << 8) | r[1]
    r = recv_exact(c, 3); return ((b & 0x0F) << 24) | (r[0] << 16) | (r[1] << 8) | r[2]

def read_sentence(c):
    ws = []
    while True:
        n = read_len(c)
        if n == 0: return ws
        ws.append(recv_exact(c, n).decode())

DATA = {
 "/system/identity/print": [["=name=MikroTik-Office"]],
 "/system/resource/print": [["=uptime=3d4h12m5s","=version=7.14.1 (stable)","=cpu-load=7","=free-memory=210000000","=total-memory=268435456","=board-name=hAP ac2"]],
 "/ip/hotspot/active/print": [["=user=u1","=address=10.0.0.5"],["=user=u2","=address=10.0.0.6"],["=user=u3","=address=10.0.0.7"]],
 "/ip/hotspot/user/print": [["=name=u1","=profile=1GB"],["=name=u2","=profile=1GB"],["=name=u3","=profile=5GB"],["=name=u4","=profile=10GB"]],
 "/ip/hotspot/user/profile/print": [["=name=default"],["=name=1GB"],["=name=5GB"],["=name=10GB"]],
}

def handle(c):
    authed = False
    try:
        while True:
            s = read_sentence(c)
            cmd, attrs = s[0], {}
            for w in s[1:]:
                if w.startswith("="):
                    k, _, v = w[1:].partition("="); attrs[k] = v
            if cmd == "/login":
                if "response" in attrs:
                    exp = "00" + hashlib.md5(b"\x00" + PASS.encode() + CHAL).hexdigest()
                    if attrs.get("name") == USER and attrs["response"] == exp:
                        authed = True; c.sendall(sentence("!done"))
                    else:
                        c.sendall(sentence("!trap", "=message=invalid user name or password (6)") + sentence("!done"))
                elif MODE == "legacy" and "password" not in attrs:
                    c.sendall(sentence("!done", "=ret=" + CHAL.hex()))
                elif MODE == "legacy":
                    # old ROS 6.x ignores =password= and returns challenge
                    c.sendall(sentence("!done", "=ret=" + CHAL.hex()))
                else:
                    if attrs.get("name") == USER and attrs.get("password") == PASS:
                        authed = True; c.sendall(sentence("!done"))
                    else:
                        c.sendall(sentence("!trap", "=message=cannot log in") + sentence("!done"))
                continue
            if not authed:
                c.sendall(sentence("!trap", "=message=not logged in") + sentence("!done")); continue
            if cmd in DATA:
                for row in DATA[cmd]: c.sendall(sentence("!re", *row))
                c.sendall(sentence("!done"))
            else:
                c.sendall(sentence("!trap", "=message=no such command") + sentence("!done"))
    except Exception:
        pass
    finally:
        c.close()

srv = socket.socket(); srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
srv.bind(("0.0.0.0", PORT)); srv.listen(5)
while True:
    conn, _ = srv.accept()
    threading.Thread(target=handle, args=(conn,), daemon=True).start()
