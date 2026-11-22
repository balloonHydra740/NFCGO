"""mfkey64 参考实现（Python，用于验证 Kotlin 端的 Crypto1 逆向与密钥恢复）。

攻击来源：Nohl《Dismantling MIFARE Classic》的 64 bit keystream 恢复（mfkey64）。
算法移植自 crapto1（GPL v2+）：lfsr_recovery64 / lfsr_rollback_bit / lfsr_rollback_word。

状态链条（与 mfkey64.c 一致）：

    key --[喂 uid^nt]--> --[喂 {Nr}，密文模式]--> --[喂 0]--> --[喂 0]--> 恢复出的状态
    恢复方向：lfsr_recovery64({Ar},{At}) 得到约第 62 拍的状态，
    回滚 2 个零字 → 回滚 {Nr}(fb=1) → 回滚 uid^nt → 48 bit 密钥。

真实抓包向量（Proxmark3 文档 mfkey_examples.md）：
  uid=14579F69 nt=CE844261 {nr}=F8049CCB {ar}=0525C84F {at}=9431CC40
  => key=091E639CB715
"""

import sys

from crypto1_ref import Crypto1, filt, parity32, bit, bebit, POLY_ODD, POLY_EVEN

S1 = [0x62141, 0x310A0, 0x18850, 0x0C428, 0x06214, 0x0310A, 0x85E30, 0xC69AD,
      0x634D6, 0xB5CDE, 0xDE8DA, 0x6F46D, 0xB3C83, 0x59E41, 0xA8995, 0xD027F,
      0x6813F, 0x3409F, 0x9E6FA]
S2 = [0x3A557B00, 0x5D2ABD80, 0x2E955EC0, 0x174AAF60, 0x0BA557B0, 0x05D2ABD8,
      0x0449DE68, 0x048464B0, 0x42423258, 0x278192A8, 0x156042D0, 0x0AB02168,
      0x43F89B30, 0x61FC4D98, 0x765EAD48, 0x7D8FDD20, 0x7EC7EE90, 0x7F63F748,
      0x79117020]
T1 = [0x4F37D, 0x279BE, 0x97A6A, 0x4BD35, 0x25E9A, 0x12F4D, 0x097A6, 0x80D66,
      0xC4006, 0x62003, 0xB56B4, 0x5AB5A, 0xA9318, 0xD0F39, 0x6879C, 0xB057B,
      0x582BD, 0x2C15E, 0x160AF, 0x8F6E2, 0xC3DC4, 0xE5857, 0x72C2B, 0x39615,
      0x98DBF, 0xC806A, 0xE0680, 0x70340, 0x381A0, 0x98665, 0x4C332, 0xA272C]
T2 = [0x3C88B810, 0x5E445C08, 0x2982A580, 0x14C152C0, 0x4A60A960, 0x253054B0,
      0x52982A58, 0x2FEC9EA8, 0x1156C4D0, 0x08AB6268, 0x42F53AB0, 0x217A9D58,
      0x161DC528, 0x0DAE6910, 0x46D73488, 0x25CB11C0, 0x52E588E0, 0x6972C470,
      0x34B96238, 0x5CFC3A98, 0x28DE96C8, 0x12CFC0E0, 0x4967E070, 0x64B3F038,
      0x74F97398, 0x7CDC3248, 0x38CE92A0, 0x1C674950, 0x0E33A4A8, 0x01B959D0,
      0x40DCACE8, 0x26CEDDF0]
C1 = [0x846B5, 0x4235A, 0x211AD]
C2 = [0x1A822E0, 0x21A822E0, 0x21A822E0]

MASK = 0xFFFFFFFF
MASK24 = 0xFFFFFF


def prng_successor(x, n):
    x = ((x >> 24) & 0xFF) | ((x >> 8) & 0xFF00) | ((x << 8) & 0xFF0000) | ((x << 24) & 0xFF000000)
    while n > 0:
        n -= 1
        x = ((x >> 1) | (((x >> 16) ^ (x >> 18) ^ (x >> 19) ^ (x >> 21)) << 31)) & MASK
    return ((x >> 24) & 0xFF) | ((x >> 8) & 0xFF00) | ((x << 8) & 0xFF0000) | ((x << 24) & 0xFF000000)


def extend_table_simple(table, k):
    """按一个 keystream 比特扩展候选表（语义等价于 crapto1 的指针版）。"""
    out = []
    for v in table:
        v <<= 1
        f0 = filt(v)
        f1 = filt(v | 1)
        if f0 != f1:
            out.append(v | (f0 ^ k))
        elif f0 == k:
            out.append(v)
            out.append(v | 1)
    return out


def lfsr_recovery64(ks2, ks3):
    """由 64 bit keystream 反推 LFSR 状态（约第 62 拍，喂入 {Ar}/{At} 之后）。"""
    oks = [0] * 32
    eks = [0] * 32
    for i in range(30, -1, -2):
        oks[i >> 1] = bebit(ks2, i)
        oks[16 + (i >> 1)] = bebit(ks3, i)
    for i in range(31, -1, -2):
        eks[i >> 1] = bebit(ks2, i)
        eks[16 + (i >> 1)] = bebit(ks3, i)

    states = []
    for i in range(0xFFFFF, -1, -1):
        if filt(i) != oks[0]:
            continue
        table = extend_table_simple([i], oks[1])
        for j in range(2, 29):
            if not table:
                break
            table = extend_table_simple(table, oks[j])
        if not table:
            continue

        low = 0
        for j in range(19):
            low = ((low << 1) | parity32(i & S1[j])) & MASK
        hi = [parity32(i & t) for t in T1]

        for tail in table:
            win = 0
            ok = True
            for j in range(3):
                tail = (tail << 1) & MASK
                tail |= parity32((i & C1[j]) ^ (tail & C2[j]))
                if filt(tail) != oks[29 + j]:
                    ok = False
                    break
            if not ok:
                continue
            for j in range(19):
                win = ((win << 1) | parity32(tail & S2[j])) & MASK
            win ^= low
            for j in range(32):
                win = ((win << 1) ^ hi[j] ^ parity32(tail & T2[j])) & MASK
                if filt(win) != eks[j]:
                    ok = False
                    break
            if not ok:
                continue
            tail = ((tail << 1) & MASK) | parity32(POLY_EVEN & tail)
            odd = (tail ^ parity32(POLY_ODD & win)) & MASK24
            states.append((odd, win & MASK24))
            if len(states) >= 8:
                return states
    return states


def rollback_bit(s, inp, fb):
    s.odd &= MASK24
    s.odd, s.even = s.even, s.odd
    out = s.even & 1
    s.even >>= 1
    out ^= POLY_EVEN & s.even
    out ^= POLY_ODD & s.odd
    out ^= 1 if inp else 0
    ret = filt(s.odd)
    out ^= ret & (1 if fb else 0)
    s.even |= (parity32(out) << 23) & MASK24
    return ret


def rollback_word(s, inp, fb=0):
    ret = 0
    for i in range(31, -1, -1):
        ret |= rollback_bit(s, bebit(inp, i), fb) << (24 ^ i)
    return ret


def get_lfsr(s):
    out = 0
    for i in range(23, -1, -1):
        out = (out << 1) | bit(s.odd, i ^ 3)
        out = (out << 1) | bit(s.even, i ^ 3)
    return out


def verify(uid, nt, enc_nr, ks2, ks3, key):
    c = Crypto1.from_key(key)
    c.word(uid ^ nt, False)
    c.word(enc_nr, True)  # 密文 + fb=1 等价于明文 + fb=0
    return c.word(0, False) == ks2 and c.word(0, False) == ks3


def mfkey64(uid, nt, enc_nr, enc_ar, enc_at, verbose=False):
    ks2 = prng_successor(nt, 64) ^ enc_ar
    ks3 = prng_successor(nt, 96) ^ enc_at
    if verbose:
        print(f"  ks2={ks2:08X} ks3={ks3:08X}")
    keys = []
    for odd, even in lfsr_recovery64(ks2, ks3):
        s = Crypto1(odd, even)
        rollback_word(s, 0, 0)
        rollback_word(s, 0, 0)
        rollback_word(s, enc_nr, 1)
        rollback_word(s, uid ^ nt, 0)
        keys.append(get_lfsr(s))
    out = []
    for k in dict.fromkeys(keys):
        if verify(uid, nt, enc_nr, ks2, ks3, k):
            out.append(k)
    return out


def main():
    vectors = [
        # uid, nt, {nr}, {ar}, {at}, expected key
        (0x14579F69, 0xCE844261, 0xF8049CCB, 0x0525C84F, 0x9431CC40, 0x091E639CB715),
        (0x9C599B32, 0x82A4166C, 0xA1E458CE, 0x6EEA41E0, 0x5CADF439, None),
        (0x52B0F519, 0x5417D1F8, 0x4D545EA7, 0xE15AC8C2, 0x5056E41B, None),
    ]
    limit = len(vectors) if "--all" in sys.argv else 1
    for uid, nt, nr, ar, at, expect in vectors[:limit]:
        print(f"UID={uid:08X} NT={nt:08X} {{NR}}={nr:08X} {{AR}}={ar:08X} {{AT}}={at:08X}")
        got = mfkey64(uid, nt, nr, ar, at, verbose=True)
        print(f"  -> {[f'{k:012X}' for k in got]}")
        if expect is not None:
            print("  MATCH" if expect in got else f"  MISMATCH (expect {expect:012X})")


if __name__ == "__main__":
    main()
