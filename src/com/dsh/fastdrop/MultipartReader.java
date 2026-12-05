package com.dsh.fastdrop;

import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * multipart/form-data 流式解析。
 * 不把文件读进内存，边收边交给 PartHandler，可在数 GB 文件上工作。
 */
final class MultipartReader {

    interface PartHandler {
        void part(String name, String filename, InputStream body) throws IOException;
    }

    private MultipartReader() {
    }

    static void parse(InputStream in, String boundary, PartHandler handler) throws IOException {
        String dash = "--" + boundary;
        byte[] crlfDash = ("\r\n" + dash).getBytes("ISO-8859-1");

        String line = null;
        while ((line = HttpCore.readLine(in)) != null) {
            if (line.equals(dash) || line.equals(dash + "--")) {
                break;
            }
        }
        if (line == null || line.endsWith("--")) {
            return;
        }

        while (true) {
            Map<String, String> hs = new LinkedHashMap<String, String>();
            while ((line = HttpCore.readLine(in)) != null && line.length() > 0) {
                int i = line.indexOf(':');
                if (i > 0) {
                    hs.put(line.substring(0, i).trim().toLowerCase(Locale.US),
                            line.substring(i + 1).trim());
                }
            }
            if (line == null) {
                return;
            }

            String cd = hs.get("content-disposition");
            String name = param(cd, "name");
            String filename = param(cd, "filename");
            if (filename != null) {
                filename = decodeUtf8Header(filename);
            } else {
                String star = param(cd, "filename*");
                if (star != null) {
                    filename = decodeStar(star);
                }
            }

            MultipartStream body = new MultipartStream(in, crlfDash);
            if (filename != null) {
                handler.part(name, filename, body);
            } else {
                drain(body);
            }

            line = HttpCore.readLine(in);
            if (line == null || line.startsWith("--")) {
                return;
            }
        }
    }

    static void drain(InputStream in) throws IOException {
        byte[] buf = new byte[8192];
        while (in.read(buf) >= 0) {
            // 丢弃
        }
    }

    /** 从 Content-Disposition 里取参数，支持带引号和不带引号。 */
    static String param(String header, String key) {
        if (header == null) {
            return null;
        }
        int from = 0;
        while (true) {
            int i = header.indexOf(key, from);
            if (i < 0) {
                return null;
            }
            int k = i + key.length();
            boolean leftOk = i == 0 || header.charAt(i - 1) == ';' || header.charAt(i - 1) == ' ';
            if (leftOk && k < header.length() && header.charAt(k) == '=') {
                String v = header.substring(k + 1).trim();
                if (v.startsWith("\"")) {
                    int e = v.indexOf('"', 1);
                    return e > 0 ? v.substring(1, e) : v.substring(1);
                }
                int e = v.indexOf(';');
                return (e >= 0 ? v.substring(0, e) : v).trim();
            }
            from = k;
        }
    }

    /** 浏览器发的 filename 是 UTF-8 原始字节，被按 ISO-8859-1 读成了字符串，这里还原。 */
    static String decodeUtf8Header(String latin1) {
        try {
            String s = new String(latin1.getBytes("ISO-8859-1"), "UTF-8");
            return s.indexOf('\uFFFD') >= 0 ? latin1 : s;
        } catch (Exception e) {
            return latin1;
        }
    }

    /** RFC 5987: UTF-8''%E4%B8%AD%E6%96%87 */
    static String decodeStar(String v) {
        int i = v.indexOf("''");
        String enc = i > 0 ? v.substring(0, i) : "UTF-8";
        String body = i > 0 ? v.substring(i + 2) : v;
        try {
            return java.net.URLDecoder.decode(body, enc);
        } catch (Exception e) {
            return body;
        }
    }

    /** 以 "\r\n--boundary" 为分隔，流式读出 part 内容。 */
    static final class MultipartStream extends InputStream {
        private final InputStream in;
        private final byte[] delim;
        private final byte[] buf = new byte[65536];
        private int start;
        private int end;
        private boolean eof;
        private boolean done;

        MultipartStream(InputStream in, byte[] delim) {
            this.in = in;
            this.delim = delim;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            int n = read(one, 0, 1);
            return n < 0 ? -1 : (one[0] & 0xff);
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (done || len == 0) {
                return done ? -1 : 0;
            }
            while (true) {
                if (end > start) {
                    int idx = indexOf(buf, start, end, delim);
                    if (idx >= 0) {
                        int n = idx - start;
                        if (n > 0) {
                            int k = Math.min(n, len);
                            System.arraycopy(buf, start, b, off, k);
                            start += k;
                            return k;
                        }
                        start = idx + delim.length;
                        done = true;
                        return -1;
                    }
                    int safe = end - start - (delim.length - 1);
                    if (safe > 0) {
                        int k = Math.min(safe, len);
                        System.arraycopy(buf, start, b, off, k);
                        start += k;
                        return k;
                    }
                }
                if (eof) {
                    if (end > start) {
                        int k = Math.min(end - start, len);
                        System.arraycopy(buf, start, b, off, k);
                        start += k;
                        return k;
                    }
                    done = true;
                    return -1;
                }
                fill();
            }
        }

        private void fill() throws IOException {
            if (start > 0) {
                System.arraycopy(buf, start, buf, 0, end - start);
                end -= start;
                start = 0;
            }
            if (end >= buf.length) {
                throw new IOException("boundary 超出缓冲");
            }
            int n = in.read(buf, end, buf.length - end);
            if (n < 0) {
                eof = true;
            } else {
                end += n;
            }
        }

        private static int indexOf(byte[] hay, int from, int to, byte[] needle) {
            int first = needle[0] & 0xff;
            int last = to - needle.length;
            for (int i = from; i <= last; i++) {
                if ((hay[i] & 0xff) != first) {
                    continue;
                }
                int j = 1;
                while (j < needle.length && hay[i + j] == needle[j]) {
                    j++;
                }
                if (j == needle.length) {
                    return i;
                }
            }
            return -1;
        }
    }
}
