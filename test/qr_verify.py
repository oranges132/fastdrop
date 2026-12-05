#!/usr/bin/env python3
"""用 qrcode 参考实现逐位比对自写 QR 编码器。"""
import subprocess
import sys

import qrcode
from qrcode.constants import ERROR_CORRECT_M
from qrcode.util import QRData, MODE_8BIT_BYTE

DATA_CW = [0, 16, 28, 44, 64, 86, 108, 124, 154, 182, 216]
CP = "out/core:out/test"


def java_matrix(text, version):
    out = subprocess.run(["java", "-cp", CP, "TestQr", text, str(version)],
                         capture_output=True, text=True, check=True).stdout
    mats = {}
    cur = None
    rows = []
    for line in out.splitlines():
        if line.startswith("MASK "):
            if cur is not None:
                mats[cur] = rows
            _, m, size = line.split()
            cur = int(m)
            rows = []
        else:
            rows.append(line)
    if cur is not None:
        mats[cur] = rows
    return mats


def ref_matrix(data, version, mask):
    qr = qrcode.QRCode(version=version, error_correction=ERROR_CORRECT_M,
                       box_size=1, border=0, mask_pattern=mask)
    qr.add_data(QRData(data, mode=MODE_8BIT_BYTE))
    qr.make(fit=False)
    return ["".join("1" if v else "0" for v in row) for row in qr.modules]


def fits(nbytes, version):
    cap = DATA_CW[version] * 8
    need = 4 + (8 if version <= 9 else 16) + nbytes * 8
    return need <= cap


texts = [
    "A",
    "http://10.0.0.123:8080/",
    "http://192.168.1.23:8080/",
    "http://192.168.100.250:8080/",
    "x" * 60,
    "中文地址测试 http://192.168.1.5:8080/",
    "y" * 150,
    "z" * 200,
]

total = 0
bad = 0
for text in texts:
    data = text.encode("utf-8")
    for version in range(1, 11):
        if not fits(len(data), version):
            continue
        got = java_matrix(text, version)
        for mask in range(8):
            ref = ref_matrix(data, version, mask)
            total += 1
            if got[mask] != ref:
                bad += 1
                if bad <= 3:
                    print("不一致: text=%r v=%d mask=%d" % (text[:20], version, mask))
                    for a, b in zip(got[mask], ref):
                        if a != b:
                            print("  我们:", a)
                            print("  参考:", b)
                            break
print("比对 %d 个矩阵，不一致 %d 个" % (total, bad))
sys.exit(1 if bad else 0)
