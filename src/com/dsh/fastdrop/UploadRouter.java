package com.dsh.fastdrop;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.security.MessageDigest;
import java.util.Locale;

/**
 * 路由：上传页面、断点续传接口、状态接口。
 * 主路径是原始字节流（X-File-Name / X-File-Size / X-File-Offset），
 * 这样手机端能把文件切片续传；multipart 只作为兜底。
 */
public final class UploadRouter implements HttpCore.Router {

    private final File dir;
    private final String page;
    private final Status status;

    public UploadRouter(File dir, String page, Status status) {
        this.dir = dir;
        this.page = page;
        this.status = status;
    }

    public void handle(HttpCore.Req req, HttpCore.Res res) throws IOException {
        String p = req.path;
        if ("GET".equals(req.method) && ("/".equals(p) || "/index.html".equals(p))) {
            res.sendHtml(200, page);
            return;
        }
        if ("GET".equals(req.method) && "/api/probe".equals(p)) {
            probe(req, res);
            return;
        }
        if ("POST".equals(req.method) && "/upload".equals(p)) {
            if (req.header("x-file-name") != null) {
                rawUpload(req, res);
            } else {
                multipartUpload(req, res);
            }
            return;
        }
        if ("GET".equals(req.method) && "/api/status".equals(p)) {
            res.sendJson(200, status.toJson());
            return;
        }
        if ("GET".equals(req.method) && "/api/files".equals(p)) {
            res.sendJson(200, status.filesJson());
            return;
        }
        res.sendText(404, "not found", "text/plain; charset=utf-8");
    }

    // ---------- 断点续传 ----------

    private void probe(HttpCore.Req req, HttpCore.Res res) throws IOException {
        String name = param(req.query, "name");
        long size = parseLong(param(req.query, "size"), -1);
        if (name == null || name.length() == 0 || size <= 0) {
            res.sendJson(400, "{\"ok\":false,\"error\":\"参数不完整\"}");
            return;
        }
        File part = partFile(HttpCore.urlDecode(name), size);
        long have = part != null && part.exists() ? part.length() : 0;
        res.sendJson(200, "{\"ok\":true,\"offset\":" + have + "}");
    }

    private void rawUpload(HttpCore.Req req, HttpCore.Res res) throws IOException {
        String name = HttpCore.urlDecode(req.header("x-file-name"));
        long size = parseLong(req.header("x-file-size"), -1);
        long offset = parseLong(req.header("x-file-offset"), 0);
        if (name == null || name.length() == 0 || size <= 0 || offset < 0) {
            res.sendJson(400, "{\"ok\":false,\"error\":\"参数不完整\"}");
            return;
        }
        ensureDir();

        File part = partFile(name, size);
        long have = part.exists() ? part.length() : 0;
        if (offset != have) {
            res.sendJson(409, "{\"ok\":false,\"expected\":" + have + "}");
            return;
        }
        if (offset >= size) {
            complete(part, name, res);
            return;
        }

        status.begin(sanitize(name), size);
        long written = 0;
        RandomAccessFile raf = null;
        try {
            raf = new RandomAccessFile(part, "rw");
            raf.seek(offset);
            byte[] buf = new byte[65536];
            int r;
            while ((r = req.body.read(buf)) > 0) {
                raf.write(buf, 0, r);
                written += r;
                status.add(r);
            }
        } catch (IOException e) {
            // 客户端断开：保留已收到的部分，等它回来续传
            status.fail("传输中断，可续传");
            closeQuietly(raf);
            return;
        }
        closeQuietly(raf);

        if (written == 0 && offset < size) {
            status.fail("没有收到数据");
            res.sendJson(400, "{\"ok\":false,\"error\":\"没有收到数据\"}");
            return;
        }
        if (offset + written < size) {
            status.fail("传输中断，可续传");
            res.sendJson(200, "{\"ok\":false,\"partial\":true,\"offset\":" + (offset + written) + "}");
            return;
        }
        complete(part, name, res);
    }

    private void complete(File part, String name, HttpCore.Res res) throws IOException {
        if (!part.exists()) {
            res.sendJson(400, "{\"ok\":false,\"error\":\"没有对应的上传记录\"}");
            return;
        }
        File target = unique(sanitize(name));
        if (!part.renameTo(target)) {
            // 有些分区不支持跨目录 rename，退化成复制
            copy(part, target);
            part.delete();
            if (!target.exists()) {
                res.sendJson(500, "{\"ok\":false,\"error\":\"保存失败\"}");
                return;
            }
        }
        status.finish(target.getName(), target.length());
        res.sendJson(200, "{\"ok\":true,\"name\":" + Status.quote(target.getName())
                + ",\"size\":" + target.length() + "}");
    }

    private File partFile(String name, long size) throws IOException {
        File parts = new File(dir, ".parts");
        if (!parts.exists() && !parts.mkdirs() && !parts.exists()) {
            throw new IOException("无法创建临时目录");
        }
        return new File(parts, key(name, size) + ".part");
    }

    private static String key(String name, long size) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] d = md.digest((name + "\n" + size).getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 8; i++) {
                sb.append(Character.forDigit((d[i] >> 4) & 0xf, 16));
                sb.append(Character.forDigit(d[i] & 0xf, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString((name + size).hashCode());
        }
    }

    // ---------- 兜底：multipart ----------

    private void multipartUpload(HttpCore.Req req, HttpCore.Res res) throws IOException {
        String ct = req.header("content-type");
        if (ct == null || ct.toLowerCase(Locale.US).indexOf("multipart/form-data") < 0) {
            res.sendJson(400, "{\"ok\":false,\"error\":\"需要 multipart/form-data\"}");
            return;
        }
        String boundary = MultipartReader.param(ct, "boundary");
        if (boundary == null || boundary.length() == 0) {
            res.sendJson(400, "{\"ok\":false,\"error\":\"缺少 boundary\"}");
            return;
        }
        ensureDir();

        status.begin("", -1);
        final File[] saved = new File[1];
        try {
            MultipartReader.parse(req.body, boundary, new MultipartReader.PartHandler() {
                public void part(String name, String filename, InputStream body) throws IOException {
                    if (saved[0] != null) {
                        MultipartReader.drain(body);
                        return;
                    }
                    String clean = sanitize(filename);
                    status.begin(clean, -1);
                    File target = unique(clean);
                    File tmp = new File(dir, target.getName() + ".part");
                    long n = 0;
                    OutputStream out = new BufferedOutputStream(new FileOutputStream(tmp), 65536);
                    try {
                        byte[] buf = new byte[65536];
                        int r;
                        while ((r = body.read(buf)) > 0) {
                            out.write(buf, 0, r);
                            n += r;
                            status.add(r);
                        }
                    } finally {
                        out.close();
                    }
                    if (n == 0) {
                        tmp.delete();
                        throw new IOException("空文件");
                    }
                    if (!tmp.renameTo(target)) {
                        tmp.delete();
                        throw new IOException("保存失败");
                    }
                    saved[0] = target;
                }
            });
        } catch (IOException e) {
            String msg = e.getMessage() == null ? "接收失败" : e.getMessage();
            status.fail(msg);
            res.sendJson(500, "{\"ok\":false,\"error\":" + Status.quote(msg) + "}");
            return;
        }
        if (saved[0] == null) {
            status.fail("没有收到文件");
            res.sendJson(400, "{\"ok\":false,\"error\":\"没有收到文件\"}");
            return;
        }
        status.finish(saved[0].getName(), saved[0].length());
        res.sendJson(200, "{\"ok\":true,\"name\":" + Status.quote(saved[0].getName())
                + ",\"size\":" + saved[0].length() + "}");
    }

    // ---------- 工具 ----------

    private void ensureDir() throws IOException {
        if (!dir.exists() && !dir.mkdirs() && !dir.exists()) {
            throw new IOException("无法创建保存目录");
        }
    }

    private static void copy(File from, File to) throws IOException {
        InputStream in = new java.io.FileInputStream(from);
        OutputStream out = new FileOutputStream(to);
        try {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
        } finally {
            try {
                in.close();
            } catch (IOException ignored) {
            }
            out.close();
        }
    }

    private static void closeQuietly(RandomAccessFile f) {
        if (f != null) {
            try {
                f.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static String param(String query, String key) {
        if (query == null) {
            return null;
        }
        int from = 0;
        while (true) {
            int i = query.indexOf(key + "=", from);
            if (i < 0) {
                return null;
            }
            boolean leftOk = i == 0 || query.charAt(i - 1) == '&';
            if (leftOk) {
                int start = i + key.length() + 1;
                int end = query.indexOf('&', start);
                return end < 0 ? query.substring(start) : query.substring(start, end);
            }
            from = i + 1;
        }
    }

    private static long parseLong(String s, long def) {
        if (s == null) {
            return def;
        }
        try {
            return Long.parseLong(s.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    static String sanitize(String name) {
        if (name == null) {
            return "file";
        }
        StringBuilder sb = new StringBuilder(name.length());
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c == '/' || c == '\\' || c == ':' || c == '*' || c == '?' || c == '"'
                    || c == '<' || c == '>' || c == '|' || c < 0x20) {
                sb.append('_');
            } else {
                sb.append(c);
            }
        }
        String s = sb.toString().trim();
        while (s.startsWith(".")) {
            s = s.substring(1);
        }
        if (s.length() == 0) {
            s = "file";
        }
        if (s.length() > 100) {
            int dot = s.lastIndexOf('.');
            String ext = dot > 0 && s.length() - dot <= 12 ? s.substring(dot) : "";
            s = s.substring(0, 100 - ext.length()) + ext;
        }
        return s;
    }

    private File unique(String name) {
        File f = new File(dir, name);
        if (!f.exists()) {
            return f;
        }
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        for (int i = 1; i < 1000; i++) {
            File g = new File(dir, base + " (" + i + ")" + ext);
            if (!g.exists()) {
                return g;
            }
        }
        return new File(dir, System.currentTimeMillis() + "-" + name);
    }
}
