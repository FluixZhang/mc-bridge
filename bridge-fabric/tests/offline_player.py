"""Tiny Minecraft 26.x offline test player, only for the audit's loopback port.

This is deliberately not a generic client: no authentication, compression,
remote address or unknown protocol handling. Packet IDs from the Mojang server
GameProtocols/ConfigurationProtocols registrations for the protocols below.
"""
import hashlib
import io
import socket
import struct
import time
import uuid

NAME = 'McsAuditPlayer'


def offline_uuid(name):
    return uuid.UUID(bytes=hashlib.md5(('OfflinePlayer:' + name).encode()).digest(), version=3)


PLAYER_UUID = offline_uuid(NAME)
# protocol version, configuration select-known-packs ID, play player-position ID
VERSIONS = {'26.1': (775, 14, 72), '26.1.1': (775, 14, 72),
            '26.1.2': (775, 14, 72), '26.2': (776, 14, 72), '26.3': (777, 15, 73)}


def varint(n):
    data = bytearray()
    while n >= 128:
        data.append(128 | n & 127)
        n >>= 7
    data.append(n)
    return bytes(data)


def read_varint(reader):
    n = 0
    for shift in range(0, 35, 7):
        raw = reader.read(1)
        if not raw:
            raise EOFError('game socket closed')
        n |= (raw[0] & 127) << shift
        if raw[0] < 128:
            return n
    raise ValueError('invalid game VarInt')


def string(s):
    data = s.encode('utf-8')
    return varint(len(data)) + data


class Player:
    def __init__(self, port, mc, name=NAME):
        self.name = name
        self.uuid = offline_uuid(name)
        self.protocol, self.known_packs, self.position = VERSIONS[mc]
        self.port = port

    def __enter__(self):
        self.sock = socket.create_connection(('127.0.0.1', self.port), timeout=15)
        self.reader = self.sock.makefile('rb')
        try:
            self.login()
        except BaseException:
            self.__exit__(None, None, None)
            raise
        return self

    def __exit__(self, *_):
        self.reader.close()
        self.sock.close()

    def send(self, packet, data=b''):
        data = varint(packet) + data
        self.sock.sendall(varint(len(data)) + data)

    def receive(self):
        n = read_varint(self.reader)
        if not 0 < n <= 2**21:
            raise ValueError(f'unexpected packet length {n}')
        raw = self.reader.read(n)
        if len(raw) != n:
            raise EOFError('short game packet')
        frame = io.BytesIO(raw)
        return read_varint(frame), frame.read()

    def login(self):
        self.send(0, varint(self.protocol) + string('localhost') + struct.pack('>HB', self.port, 2))
        self.send(0, string(self.name) + self.uuid.bytes)
        packet, data = self.receive()
        assert packet == 2, ('expected offline login success', packet, data[:200])
        self.send(3)  # LoginAcknowledged
        deadline = time.monotonic() + 30
        while time.monotonic() < deadline:
            packet, data = self.receive()
            if packet in (4, 5):  # keep-alive / ping (including Fabric networking probes)
                self.send(packet, data)
            elif packet == self.known_packs:
                self.send(7, b'\0')  # empty known pack list; server supplies all registries
            elif packet == 3:
                self.send(3)  # FinishConfiguration
                break
            elif packet == 2:
                raise AssertionError(('configuration disconnect', data[:200]))
        else:
            raise TimeoutError('game configuration deadline')
        while time.monotonic() < deadline:
            packet, data = self.receive()
            if packet == self.position:
                position = io.BytesIO(data)
                ack = varint(read_varint(position))
                if self.protocol == 777:
                    # 26.3 requires absolute position and rotation in the acknowledgement.
                    x, y, z, _, _, _, yaw, pitch, _ = struct.unpack('>6d2fI', position.read())
                    ack += struct.pack('>3d2f', x, y, z, yaw, pitch)
                self.send(0, ack)
                self.send(44)  # PlayerLoaded
                # IPC runs over another socket. Wait for a private reply on the game socket
                # before the audit issues /kill, so it cannot race initial load invulnerability.
                ready = 'ready-' + self.uuid.hex[:12]
                self.command(f'tell {self.name} {ready}')
                self.expect_echo(ready)
                return
        raise TimeoutError('player spawn deadline')

    def chat(self, text):
        self.send(9, string(text) + struct.pack('>qq', time.time_ns() // 1000000, 0) + bytes(6))

    def command(self, text):
        self.send(7, string(text))

    def expect_echo(self, text, kind='disguised', *, expanded_player=None):
        expected = {'disguised': 33, 'public': 66 if self.protocol == 777 else 65,
                    'system': 124 if self.protocol == 777 else 121}[kind]
        deadline = time.monotonic() + 10
        while time.monotonic() < deadline:
            packet, data = self.receive()
            if packet == expected and text.encode() in data:
                if expanded_player is not None:
                    # The prefix and expanded selector can be separate text components in NBT.
                    assert expanded_player.encode() in data and b'@a' not in data, (text, data)
                return packet
        raise TimeoutError('no clientbound message containing ' + text)
