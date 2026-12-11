"""Minimal RCON client (stdlib only). Usage: python3 rcon.py "<command>" """
import os
import socket
import struct
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
RUN = Path(os.environ.get("MCA_RUN", ROOT / "run"))


class Rcon:
    def __init__(self, host="127.0.0.1", port=25575, password=None, timeout=10.0):
        if password is None:
            password = (RUN / "rcon-password").read_text().strip()
        self.sock = socket.create_connection((host, port), timeout=timeout)
        self._id = 0
        if self._send(3, password)[0] == -1:
            raise PermissionError("RCON auth failed")

    def _send(self, kind, body):
        self._id += 1
        data = struct.pack("<ii", self._id, kind) + body.encode() + b"\x00\x00"
        self.sock.sendall(struct.pack("<i", len(data)) + data)
        return self._recv()

    def _recv(self):
        def read(n):
            buf = b""
            while len(buf) < n:
                chunk = self.sock.recv(n - len(buf))
                if not chunk:
                    raise ConnectionError("RCON closed")
                buf += chunk
            return buf

        (length,) = struct.unpack("<i", read(4))
        payload = read(length)
        rid, kind = struct.unpack("<ii", payload[:8])
        return rid, payload[8:-2].decode("utf-8", "replace")

    def cmd(self, command):
        return self._send(2, command)[1]

    def close(self):
        self.sock.close()


if __name__ == "__main__":
    r = Rcon()
    print(r.cmd(" ".join(sys.argv[1:])))
    r.close()
