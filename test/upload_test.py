#!/usr/bin/env python3
"""端到端测试：对桌面端跑的同一份 HttpCore/UploadRouter 做真实 HTTP 校验。"""
import hashlib
import http.client
import os
import random
import sys
import time
import json

HOST = "127.0.0.1"
PORT = int(sys.argv[1])
DIR = sys.argv[2]

fails = []


def check(name, cond, detail=""):
    print(("  ok   " if cond else "  FAIL ") + name + (("  <- " + str(detail)) if (detail and not cond) else ""))
    if not cond:
        fails.append(name)


def multipart(files, extra=None):
    b = "----fdtest%d" % random.randint(100000, 999999)
    out = b""
    for (fname, data) in files:
        out += ("--%s\r\n" % b).encode()
        out += ('Content-Disposition: form-data; name="file"; filename="%s"\r\n' % fname).encode("utf-8")
        out += b"Content-Type: application/octet-stream\r\n\r\n"
        out += data + b"\r\n"
    if extra:
        for (k, v) in extra:
            out += ("--%s\r\n" % b).encode()
            out += ('Content-Disposition: form-data; name="%s"\r\n\r\n' % k).encode()
            out += v.encode() + b"\r\n"
    out += ("--%s--\r\n" % b).encode()
    return b, out


def post(body, boundary, chunked=False):
    c = http.client.HTTPConnection(HOST, PORT, timeout=60)
    if chunked:
        c.putrequest("POST", "/upload")
        c.putheader("Content-Type", "multipart/form-data; boundary=%s" % boundary)
        c.putheader("Transfer-Encoding", "chunked")
        c.endheaders()
        for i in range(0, len(body), 8192):
            part = body[i:i + 8192]
            c.send(("%x\r\n" % len(part)).encode() + part + b"\r\n")
        c.send(b"0\r\n\r\n")
    else:
        c.request("POST", "/upload", body,
                  {"Content-Type": "multipart/form-data; boundary=%s" % boundary})
    r = c.getresponse()
    data = r.read()
    c.close()
    return r.status, data


def get(path):
    c = http.client.HTTPConnection(HOST, PORT, timeout=30)
    c.request("GET", path)
    r = c.getresponse()
    data = r.read()
    c.close()
    return r.status, data


print("=== 1. 上传页 ===")
st, data = get("/")
check("GET / 200", st == 200, st)
check("页面含标题", "文件快传 TEST".encode() in data, data[:80])

print("=== 2. 5MB 随机文件 + 中文名 ===")
payload = os.urandom(5 * 1024 * 1024)
sha = hashlib.sha256(payload).hexdigest()
boundary, body = multipart([("测试视频 4K.mp4", payload)])
t0 = time.time()
st, resp = post(body, boundary)
dt = time.time() - t0
check("上传 200", st == 200, (st, resp[:120]))
j = json.loads(resp)
check("返回 ok", j.get("ok") is True, j)
check("大小一致", j.get("size") == len(payload), (j.get("size"), len(payload)))
saved = os.path.join(DIR, "测试视频 4K.mp4")
check("落盘存在", os.path.exists(saved), saved)
if os.path.exists(saved):
    check("sha256 一致", hashlib.sha256(open(saved, "rb").read()).hexdigest() == sha)
print("     速度 %.1f MB/s" % (len(payload) / 1024 / 1024 / max(dt, 0.001)))

print("=== 3. chunked 编码上传 ===")
small = "你好，电视！".encode("utf-8")
boundary, body = multipart([("note.txt", small)])
st, resp = post(body, boundary, chunked=True)
check("chunked 200", st == 200, (st, resp[:120]))
check("chunked 内容正确", open(os.path.join(DIR, "note.txt"), "rb").read() == small)

print("=== 4. 同名文件不覆盖 ===")
bd, bd_body = multipart([("note.txt", b"second")])
st, resp = post(bd_body, bd)
check("200", st == 200, resp[:120])
check("生成 (1)", os.path.exists(os.path.join(DIR, "note (1).txt")), os.listdir(DIR))

print("=== 5. 路径穿越被清洗 ===")
bd, bd_body = multipart([("../../evil.sh", b"x")])
st, resp = post(bd_body, bd)
check("200", st == 200, resp[:120])
check("没有逃出目录", not os.path.exists(os.path.join(DIR, "..", "..", "evil.sh")))
check("落在目录内", any("evil" in f for f in os.listdir(DIR)), os.listdir(DIR))

print("=== 6. 一次请求两个 part，只取第一个 ===")
boundary, body = multipart([("a.bin", b"AAA"), ("b.bin", b"BBB")])
st, resp = post(body, boundary)
check("200", st == 200, resp[:120])
check("a.bin 正确", open(os.path.join(DIR, "a.bin"), "rb").read() == b"AAA")
check("b.bin 被忽略", not os.path.exists(os.path.join(DIR, "b.bin")))

print("=== 7. 状态接口 ===")
st, data = get("/api/status")
check("200", st == 200, st)
j = json.loads(data)
check("空闲状态", j.get("state") == 0, j)
st2, data2 = get("/api/files")
j2 = json.loads(data2)
check("最近列表含 a.bin", st2 == 200 and any(f.get("n") == "a.bin" for f in j2.get("files", [])), j2)

print("=== 8. 404 ===")
st, _ = get("/nothing")
check("404", st == 404, st)

print("=== 9. 空文件被拒绝 ===")
bd, bd_body = multipart([("empty.txt", b"")])
st, resp = post(bd_body, bd)
check("非 2xx", st >= 400, (st, resp[:120]))

print()
if fails:
    print("失败 %d 项: %s" % (len(fails), fails))
    sys.exit(1)
print("全部通过")
