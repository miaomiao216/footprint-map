#!/usr/bin/env python3
"""足迹地图增量更新补丁生成/应用。

格式 FPD1:
  magic 4B 'FPD1', int64 new_len, 32B sha256(new), int32 op_count
  op: byte type
    0 COPY:    int64 old_offset, int64 length
    1 LITERAL: int32 compressed_len, int32 raw_len, zlib bytes
大端序，与 Java PatchUtil 对应。
用法:
  make_patch.py make <old.apk> <new.apk> <out.fpd>
  make_patch.py apply <old.apk> <patch.fpd> <out.apk>
"""
import hashlib, struct, sys, zlib

CHUNK = 4096
STEP = 1024
MIN_MATCH = 256


def common_prefix(old, oi, new, ni):
    maxlen = min(len(old) - oi, len(new) - ni)
    n = 0
    # 倍增切片比较（C 速度）
    step = 4096
    while n < maxlen:
        take = min(step, maxlen - n)
        if old[oi + n:oi + n + take] == new[ni + n:ni + n + take]:
            n += take
            step *= 2
        else:
            # 二分找分界
            lo, hi = 0, take
            while lo < hi:
                mid = (lo + hi + 1) // 2
                if old[oi + n:oi + n + mid] == new[ni + n:ni + n + mid]:
                    lo = mid
                else:
                    hi = mid - 1
            n += lo
            break
    return n


def common_suffix(old, oi, new, ni, limit):
    # oi/ni 为匹配起点（不含），向前扩展至多 limit 字节
    maxlen = min(oi, ni, limit)
    n = 0
    step = 4096
    while n < maxlen:
        take = min(step, maxlen - n)
        if old[oi - n - take:oi - n] == new[ni - n - take:ni - n]:
            n += take
            step *= 2
        else:
            lo, hi = 0, take
            while lo < hi:
                mid = (lo + hi + 1) // 2
                if old[oi - n - mid:oi - n] == new[ni - n - mid:ni - n]:
                    lo = mid
                else:
                    hi = mid - 1
            n += lo
            break
    return n


def make_ops(old, new):
    ops = []  # ('copy', off, len) / ('lit', start, len)
    pos = 0          # new 中已处理位置
    lit_start = 0    # 当前字面量起点
    n = len(new)
    while pos < n:
        probe = new[pos:pos + CHUNK]
        if len(probe) < MIN_MATCH:
            break
        oi = old.find(probe)
        if oi < 0:
            pos += STEP
            continue
        # 向前扩展（回收字面量尾部与旧文件相同的部分）
        back = common_suffix(old, oi, new, pos, pos - lit_start)
        oi -= back
        mstart = pos - back
        mlen = back + common_prefix(old, oi + back, new, pos)
        if mlen < MIN_MATCH:
            pos += STEP
            continue
        if mstart > lit_start:
            ops.append(('lit', lit_start, mstart - lit_start))
        ops.append(('copy', oi, mlen))
        pos = mstart + mlen
        lit_start = pos
    if lit_start < n:
        ops.append(('lit', lit_start, n - lit_start))
    # 合并相邻 copy（旧偏移连续）
    merged = []
    for op in ops:
        if (merged and op[0] == 'copy' and merged[-1][0] == 'copy'
                and merged[-1][1] + merged[-1][2] == op[1]):
            merged[-1] = ('copy', merged[-1][1], merged[-1][2] + op[2])
        else:
            merged.append(op)
    return merged


def make(old_path, new_path, out_path):
    old = open(old_path, 'rb').read()
    new = open(new_path, 'rb').read()
    ops = make_ops(old, new)
    sha = hashlib.sha256(new).digest()
    with open(out_path, 'wb') as f:
        f.write(b'FPD1')
        f.write(struct.pack('>q', len(new)))
        f.write(sha)
        f.write(struct.pack('>i', len(ops)))
        for op in ops:
            if op[0] == 'copy':
                f.write(struct.pack('>bqq', 0, op[1], op[2]))
            else:
                raw = new[op[1]:op[1] + op[2]]
                comp = zlib.compress(raw, 9)
                f.write(struct.pack('>bii', 1, len(comp), len(raw)))
                f.write(comp)
    import os
    print(f"old={len(old)} new={len(new)} patch={os.path.getsize(out_path)} ops={len(ops)}")
    print("old_sha256=" + hashlib.sha256(old).hexdigest())
    print("new_sha256=" + sha.hex())


def apply(old_path, patch_path, out_path):
    old = open(old_path, 'rb').read()
    data = open(patch_path, 'rb').read()
    assert data[:4] == b'FPD1', 'bad magic'
    off = 4
    new_len, = struct.unpack_from('>q', data, off); off += 8
    sha = data[off:off + 32]; off += 32
    count, = struct.unpack_from('>i', data, off); off += 4
    out = bytearray()
    for _ in range(count):
        t = data[off]; off += 1
        if t == 0:
            o, l = struct.unpack_from('>qq', data, off); off += 16
            out += old[o:o + l]
        elif t == 1:
            cl, rl = struct.unpack_from('>ii', data, off); off += 8
            raw = zlib.decompress(data[off:off + cl]); off += cl
            assert len(raw) == rl
            out += raw
        else:
            raise ValueError('bad op %d' % t)
    assert len(out) == new_len, (len(out), new_len)
    assert hashlib.sha256(bytes(out)).digest() == sha, 'sha mismatch'
    open(out_path, 'wb').write(out)
    print(f"applied ok size={len(out)} sha256={sha.hex()}")


if __name__ == '__main__':
    if sys.argv[1] == 'make':
        make(sys.argv[2], sys.argv[3], sys.argv[4])
    elif sys.argv[1] == 'apply':
        apply(sys.argv[2], sys.argv[3], sys.argv[4])
    else:
        sys.exit(__doc__)
