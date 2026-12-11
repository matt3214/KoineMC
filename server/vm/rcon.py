#!/usr/bin/env python3
"""Minimal Minecraft RCON client. Usage: rcon.py <command...>
Reads host/port/password from /opt/minecraft/server/server.properties."""
import socket
import struct
import sys

PROPS = "/opt/minecraft/server/server.properties"


def props():
    out = {}
    for line in open(PROPS, encoding="utf-8"):
        if "=" in line and not line.startswith("#"):
            k, v = line.rstrip("\n").split("=", 1)
            out[k] = v
    return out


def packet(sock, rid, kind, body):
    data = struct.pack("<ii", rid, kind) + body.encode("utf-8") + b"\x00\x00"
    sock.sendall(struct.pack("<i", len(data)) + data)


def read(sock):
    def exact(n):
        buf = b""
        while len(buf) < n:
            chunk = sock.recv(n - len(buf))
            if not chunk:
                raise ConnectionError("rcon closed")
            buf += chunk
        return buf
    (length,) = struct.unpack("<i", exact(4))
    payload = exact(length)
    rid, kind = struct.unpack("<ii", payload[:8])
    return rid, payload[8:-2].decode("utf-8", "replace")


def run(command, timeout=10):
    p = props()
    with socket.create_connection(("127.0.0.1", int(p.get("rcon.port", 25575))), timeout=timeout) as s:
        packet(s, 1, 3, p["rcon.password"])
        rid, _ = read(s)
        if rid == -1:
            raise PermissionError("rcon auth failed")
        packet(s, 2, 2, command)
        _, body = read(s)
        return body


if __name__ == "__main__":
    print(run(" ".join(sys.argv[1:])))
