"""Execute actual authored ARM iAP2 0x5204 wired lane producer and validate private ELF output."""
import argparse
import hashlib
import json
import struct
from pathlib import Path
from unicorn import UC_ARCH_ARM, UC_HOOK_CODE, UC_HOOK_INTR, UC_MODE_THUMB, Uc
from unicorn.arm_const import (
    UC_ARM_REG_LR,
    UC_ARM_REG_R0,
    UC_ARM_REG_R1,
    UC_ARM_REG_R2,
    UC_ARM_REG_R3,
    UC_ARM_REG_R4,
    UC_ARM_REG_R5,
    UC_ARM_REG_R6,
    UC_ARM_REG_R7,
    UC_ARM_REG_R8,
    UC_ARM_REG_R9,
    UC_ARM_REG_R10,
    UC_ARM_REG_R11,
    UC_ARM_REG_SP,
)

R = Path(__file__).resolve().parents[1]
P = json.loads((R / 'tools/iap2-lane-native/recipe.json').read_text(encoding='utf-8'))


def execute(image, base, data=b'\x00\x06\x00\x00\x00\x05', failure=None, length=None, null_data=False):
    u = Uc(UC_ARCH_ARM, UC_MODE_THUMB)
    u.mem_map(base, 0x200000)
    u.mem_write(base, image)
    sp = base + 0x100000
    body = base + 0x120000
    if data:
        u.mem_write(body, data)
    sent = []
    calls = []
    regs = [
        UC_ARM_REG_R0, UC_ARM_REG_R1, UC_ARM_REG_R2, UC_ARM_REG_R3,
        UC_ARM_REG_R4, UC_ARM_REG_R5, UC_ARM_REG_R6, UC_ARM_REG_R7,
        UC_ARM_REG_R8, UC_ARM_REG_R9, UC_ARM_REG_R10, UC_ARM_REG_R11,
    ]
    for i, r in enumerate(regs):
        u.reg_write(r, 0x200 + i)
    u.reg_write(UC_ARM_REG_R2, 0 if null_data else body)
    u.reg_write(UC_ARM_REG_R3, (len(data) if length is None else length) & 0xffffffff)
    u.reg_write(UC_ARM_REG_SP, sp)
    u.reg_write(UC_ARM_REG_LR, (base + 0x150000) | 1)
    before = [u.reg_read(r) for r in regs]
    before_lr = u.reg_read(UC_ARM_REG_LR)

    def intr(uc, n, user):
        nr = uc.reg_read(UC_ARM_REG_R7)
        a = [uc.reg_read(r) for r in regs[:4]]
        calls.append(nr)
        if nr == 281:
            assert a[:3] == [1, 1 | 0x800 | 0x80000, 0]
            result = -1 if failure == 'socket' else 42
        elif nr == 283:
            assert a[0] == 42
            address = bytes(uc.mem_read(a[1], a[2]))
            assert address == b'\x01\x00\x00gen5wkr.aa.tbt'
            result = -1 if failure == 'connect' else 0
        elif nr == 195:
            name = bytes(uc.mem_read(a[0], 28)).split(b'\0')[0]
            assert name == b'/data/data/kr.gen5w.core'
            uc.mem_write(a[1] + 24, struct.pack('<I', 10023))
            result = -1 if failure == 'stat' else 0
        elif nr == 295:
            assert a[:3] == [42, 1, 17]
            uc.mem_write(a[3], struct.pack('<III', 12, 10024 if failure == 'identity' else 10023, 10023))
            result = -1 if failure == 'credentials' else 0
        elif nr == 289:
            assert a[0] == 42 and a[3] == 0x4040
            sent.append(bytes(uc.mem_read(a[1], a[2])))
            result = a[2] - 1 if failure == 'partial' else a[2]
        elif nr == 6:
            assert a[0] == 42
            result = 0
        else:
            raise AssertionError('unexpected syscall ' + str(nr))
        uc.reg_write(UC_ARM_REG_R0, result & 0xffffffff)

    returned = [False]

    def stop(uc, address, size, user):
        if address == base + 0x2363c:
            raise AssertionError('must not fall through to broken stock 0x2363c')
        if address == base + 0x150000:
            returned[0] = True
            uc.emu_stop()

    u.hook_add(UC_HOOK_INTR, intr)
    u.hook_add(UC_HOOK_CODE, stop)
    u.emu_start((base + 0x23638) | 1, base + 0x150010, count=100000)

    after = [u.reg_read(r) for r in regs]
    assert returned[0], 'lane_entry must return to caller LR'
    assert u.reg_read(UC_ARM_REG_SP) == sp, 'balanced stack expected on direct return'
    assert after[0] == 0, ('expected clean 0 return, got', after[0])
    # Callee-saved registers r4..r11 must be preserved on return.
    for i in range(4, 12):
        assert before[i] == after[i], ('register ABI clobber', i)
    return sent, calls


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--stock', type=Path, required=True)
    ap.add_argument('--patched', type=Path, required=True)
    x = ap.parse_args()
    old = x.stock.read_bytes()
    image = x.patched.read_bytes()
    assert hashlib.sha256(old).hexdigest() == P['original_sha256']
    assert hashlib.sha256(image).hexdigest() == P['patched_sha256']
    assert struct.unpack_from('<3I', image, 0x30c7c) == (0x26f2f, 0x5204, 0x26c26), '0x5204 control table entry mismatch'
    phoff = struct.unpack_from('<I', image, 28)[0]
    n = struct.unpack_from('<H', image, 44)[0]
    ph = [struct.unpack_from('<8I', image, phoff + i * 32) for i in range(n)]
    assert any(p[0] == 1 and p[2] <= P['payload_address'] < p[2] + p[5] and p[6] == 5 for p in ph)

    for base in (0x1000000, 0x31000000):
        payload = b'\x00\x06\x00\x00\x00\x05\x00\x06\x00\x01\x00\x02'
        sent, calls = execute(image, base, payload)
        expected = (
            b'CPL1' + struct.pack('>I', len(payload) + 6) +
            b'\x40\x40' + struct.pack('>HH', len(payload) + 6, 0x5204) +
            payload
        )
        assert b''.join(sent) == expected
        for fault in ('socket', 'connect', 'stat', 'credentials', 'identity', 'partial'):
            _, fcalls = execute(image, base, payload, failure=fault)
            assert fcalls[-1] == 6 or fcalls == [281]
        for bad_len in (0, -1, 4091):
            s2, c2 = execute(image, base, payload, length=bad_len)
            assert not s2 and not c2
        s3, c3 = execute(image, base, payload, null_data=True)
        assert not s3 and not c3
    print('PASS actual ARM native wired iAP2 0x5204 lane producer: 2 ASLR bases, ABI, fault isolation, bounds, ELF executable segment and private hashes')


if __name__ == '__main__':
    main()
