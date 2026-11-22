"""Crypto1 参考实现（独立 Python 移植，用于与 Android 端 Kotlin 实现交叉验证）。

移植自 crapto1 / mfoc 的 crypto1.c、mf_auth 流程。
"""

POLY_ODD = 0x29CE5C
POLY_EVEN = 0x870804


def bit(x, n):
    return (x >> n) & 1


def bebit(x, n):
    return bit(x, n ^ 24)


def parity32(x):
    x &= 0xFFFFFFFF
    x ^= x >> 16
    x ^= x >> 8
    x ^= x >> 4
    x &= 0xF
    return (0x6996 >> x) & 1


def filt(x):
    x &= 0xFFFFFFFF
    f = (0xf22c0 >> (x & 0xF)) & 16
    f |= (0x6c9c0 >> ((x >> 4) & 0xF)) & 8
    f |= (0x3c8b0 >> ((x >> 8) & 0xF)) & 4
    f |= (0x1e458 >> ((x >> 12) & 0xF)) & 2
    f |= (0x0d938 >> ((x >> 16) & 0xF)) & 1
    return bit(0xEC57E80A, f)


class Crypto1:
    def __init__(self, odd=0, even=0):
        self.odd = odd
        self.even = even

    @classmethod
    def from_key(cls, key_int48):
        odd = even = 0
        for i in range(47, 0, -2):
            odd = (odd << 1) | bit(key_int48, (i - 1) ^ 7)
            even = (even << 1) | bit(key_int48, i ^ 7)
        return cls(odd, even)

    def bit(self, inp, enc):
        ret = filt(self.odd)
        feedin = ret if enc else 0
        feedin ^= inp & 1
        feedin ^= POLY_ODD & self.odd
        feedin ^= POLY_EVEN & self.even
        self.even = ((self.even << 1) | parity32(feedin)) & 0xFFFFFFFF
        self.odd, self.even = self.even, self.odd
        return ret

    def byte(self, inp, enc):
        ret = 0
        for i in range(8):
            ret |= self.bit(bit(inp, i), enc) << i
        return ret

    def word(self, inp, enc):
        ret = 0
        for i in range(32):
            ret |= self.bit(bebit(inp, i), enc) << (i ^ 24)
        return ret


def nr_encrypt(uid_int, key_int48, nt, nr):
    c = Crypto1.from_key(key_int48)
    c.word(uid_int ^ nt, False)
    out = bytearray()
    nr_bytes = nr.to_bytes(4, "big")
    for b in nr_bytes:
        out.append((c.byte(b, False) ^ b) & 0xFF)
    return bytes(out)


def main():
    cases = [
        ("045A6B7C", "000000000000", 0x0A0B0C0D, 0x11223344),
        ("045A6B7C", "FFFFFFFFFFFF", 0x0A0B0C0D, 0x11223344),
        ("11223344", "A0A1A2A3A4A5", 0xDEADBEEF, 0xCAFEBABE),
        ("DEADBEEF", "FFFFFFFFFFFF", 0x00000000, 0x00000000),
    ]
    for uid, key, nt, nr in cases:
        uid_int = int(uid, 16)
        key_int = int(key, 16)
        enc = nr_encrypt(uid_int, key_int, nt, nr)
        print(f"UID={uid} KEY={key} NT={nt:08X} NR={nr:08X} NRENC={enc.hex().upper()}")


if __name__ == "__main__":
    main()
