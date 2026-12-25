# 生成 native-core/crates/tf-core/src/han_order.bin：U+4E00–U+9FFF 每字两字节，拼音音节序×8+声调，0 表示没有读音。
# 离线文件夹排序用它贴近服务端的中文（拼音）排序。用法：python3 scripts/gen-han-order.py 输出路径（需 pypinyin）

import struct, sys
from pypinyin import pinyin, Style
out = sys.argv[1]
reads = {}
for cp in range(0x4E00, 0xA000):
    r = pinyin(chr(cp), style=Style.TONE3, neutral_tone_with_five=True, errors=lambda x: [''])[0][0]
    if not r or not r[-1].isdigit():
        continue
    syl, tone = r[:-1], int(r[-1])
    reads[cp] = (syl, tone)
# lu < lü < luan: ü sorts as u followed by a mark below every letter
key = lambda s: s.replace('v', 'u!')
syls = sorted({s for s, _ in reads.values()}, key=key)
rank = {s: i + 1 for i, s in enumerate(syls)}
buf = bytearray()
for cp in range(0x4E00, 0xA000):
    v = 0
    if cp in reads:
        s, t = reads[cp]
        v = rank[s] * 8 + t
    buf += struct.pack('<H', v)
open(out, 'wb').write(buf)
print(len(syls), len(reads), len(buf))
