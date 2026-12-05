package com.dsh.fastdrop;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 极简 HTTP/1.1 服务端。
 * 只依赖 java.io / java.net，可在 Android 4.4 (Dalvik) 上运行，不依赖 WebView。
 */
public final class HttpCore {

    public interface Router {
        void handle(Req req, Res res) throws IOException;
    }

    public static final class Req {
        public String method = "";
        public String path = "/";
        public String query = "";
        public final Map<String, String> headers = new HashMap<String, String>();
        public InputStream body;
        public long contentLength = -1;

        public String header(String name) {
            return headers.get(name.toLowerCase(Locale.US));
        }
    }

    public static final class Res {
        private final OutputStream out;

        Res(OutputStream out) {
            this.out = out;
        }

        private void head(int code, String type, long len) throws IOException {
            StringBuilder sb = new StringBuilder(192);
            sb.append("HTTP/1.1 ").append(code).append(' ').append(reason(code)).append("\r\n");
            if (type != null) {
                sb.append("Content-Type: ").append(type).append("\r\n");
            }
            if (len >= 0) {
                sb.append("Content-Length: ").append(len).append("\r\n");
            }
            sb.append("Cache-Control: no-store\r\n");
            sb.append("Connection: close\r\n\r\n");
            out.write(sb.toString().getBytes("ISO-8859-1"));
            out.flush();
        }

        public void send(int code, String type, byte[] data) throws IOException {
            head(code, type, data.length);
            out.write(data);
            out.flush();
        }

        public void sendJson(int code, String json) throws IOException {
            send(code, "application/json; charset=utf-8", json.getBytes("UTF-8"));
        }

        public void sendHtml(int code, String html) throws IOException {
            send(code, "text/html; charset=utf-8", html.getBytes("UTF-8"));
        }

        public void sendText(int code, String text, String type) throws IOException {
            send(code, type, text.getBytes("UTF-8"));
        }

        private static String reason(int code) {
            switch (code) {
                case 200: return "OK";
                case 400: return "Bad Request";
                case 404: return "Not Found";
                case 405: return "Method Not Allowed";
                case 500: return "Internal Server Error";
                default: return "OK";
            }
        }
    }

    private final Router router;
    private ServerSocket server;
    private volatile boolean running;
    private final AtomicInteger busy = new AtomicInteger();

    public HttpCore(Router router) {
        this.router = router;
    }

    /** 从 preferredPort 开始尝试，被占用就往后找，最多试 20 个。返回实际端口。 */
    public int start(int preferredPort) throws IOException {
        IOException last = null;
        for (int p = preferredPort; p < preferredPort + 20; p++) {
            ServerSocket ss = new ServerSocket();
            try {
                ss.setReuseAddress(true);
                ss.bind(new InetSocketAddress(p), 16);
            } catch (IOException e) {
                last = e;
                try {
                    ss.close();
                } catch (IOException ignored) {
                }
                continue;
            }
            server = ss;
            break;
        }
        if (server == null) {
            throw last != null ? last : new IOException("端口绑定失败");
        }
        running = true;
        Thread t = new Thread(new Runnable() {
            public void run() {
                acceptLoop();
            }
        }, "fastdrop-accept");
        t.setDaemon(true);
        t.start();
        return server.getLocalPort();
    }

    public int port() {
        return server == null ? -1 : server.getLocalPort();
    }

    public void stop() {
        running = false;
        ServerSocket s = server;
        server = null;
        if (s != null) {
            try {
                s.close();
            } catch (IOException ignored) {
            }
        }
    }

    private void acceptLoop() {
        while (running) {
            ServerSocket ss = server;
            if (ss == null) {
                return;
            }
            final Socket sock;
            try {
                sock = ss.accept();
            } catch (IOException e) {
                if (!running) {
                    return;
                }
                continue;
            }
            if (busy.incrementAndGet() > 8) {
                busy.decrementAndGet();
                try {
                    sock.close();
                } catch (IOException ignored) {
                }
                continue;
            }
            Thread t = new Thread(new Runnable() {
                public void run() {
                    try {
                        serve(sock);
                    } catch (Throwable ignored) {
                    } finally {
                        busy.decrementAndGet();
                        try {
                            sock.close();
                        } catch (IOException ignored) {
                        }
                    }
                }
            }, "fastdrop-conn");
            t.setDaemon(true);
            t.start();
        }
    }

    private void serve(Socket sock) throws IOException {
        sock.setSoTimeout(120000);
        sock.setTcpNoDelay(true);
        InputStream raw = new BufferedInputStream(sock.getInputStream(), 8192);
        OutputStream os = new BufferedOutputStream(sock.getOutputStream(), 16384);

        String line = readLine(raw);
        if (line == null || line.length() == 0) {
            return;
        }
        String[] parts = line.split(" ");
        if (parts.length < 2) {
            return;
        }
        Req req = new Req();
        req.method = parts[0];
        String target = parts[1];
        int q = target.indexOf('?');
        if (q >= 0) {
            req.query = target.substring(q + 1);
            target = target.substring(0, q);
        }
        req.path = urlDecode(target);

        while ((line = readLine(raw)) != null && line.length() > 0) {
            int i = line.indexOf(':');
            if (i > 0) {
                req.headers.put(line.substring(0, i).trim().toLowerCase(Locale.US),
                        line.substring(i + 1).trim());
            }
        }

        String cl = req.header("content-length");
        if (cl != null) {
            try {
                req.contentLength = Long.parseLong(cl.trim());
            } catch (NumberFormatException ignored) {
            }
        }
        String expect = req.header("expect");
        if (expect != null && expect.toLowerCase(Locale.US).indexOf("100-continue") >= 0) {
            os.write("HTTP/1.1 100 Continue\r\n\r\n".getBytes("ISO-8859-1"));
            os.flush();
        }
        req.body = bodyStream(raw, req.header("transfer-encoding"), req.contentLength);

        router.handle(req, new Res(os));
    }

    static InputStream bodyStream(InputStream in, String te, long len) {
        if (te != null && te.toLowerCase(Locale.US).indexOf("chunked") >= 0) {
            return new Chunked(in);
        }
        return new Limited(in, len > 0 ? len : 0);
    }

    /** 读一行（ISO-8859-1 解码），跳过 CR，超长抛异常。 */
    static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream(96);
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') {
                break;
            }
            if (c != '\r') {
                b.write(c);
            }
            if (b.size() > 8192) {
                throw new IOException("header too long");
            }
        }
        if (c == -1 && b.size() == 0) {
            return null;
        }
        return new String(b.toByteArray(), "ISO-8859-1");
    }

    static String urlDecode(String s) {
        if (s.indexOf('%') < 0) {
            return s;
        }
        ByteArrayOutputStream b = new ByteArrayOutputStream(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '%' && i + 2 < s.length()) {
                try {
                    b.write(Integer.parseInt(s.substring(i + 1, i + 3), 16));
                    i += 2;
                    continue;
                } catch (Exception ignored) {
                }
            }
            b.write(c & 0xff);
        }
        try {
            return new String(b.toByteArray(), "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }

    static final class Limited extends InputStream {
        private final InputStream in;
        private long left;

        Limited(InputStream in, long n) {
            this.in = in;
            this.left = n;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            int n = read(one, 0, 1);
            return n < 0 ? -1 : (one[0] & 0xff);
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (left <= 0) {
                return -1;
            }
            int n = in.read(b, off, (int) Math.min((long) len, left));
            if (n > 0) {
                left -= n;
            }
            return n;
        }
    }

    static final class Chunked extends InputStream {
        private final InputStream in;
        private long remain;
        private boolean eof;

        Chunked(InputStream in) {
            this.in = in;
        }

        private boolean ensure() throws IOException {
            while (remain <= 0) {
                if (eof) {
                    return false;
                }
                String line = readLine(in);
                if (line == null) {
                    eof = true;
                    return false;
                }
                int semi = line.indexOf(';');
                if (semi >= 0) {
                    line = line.substring(0, semi);
                }
                line = line.trim();
                if (line.length() == 0) {
                    continue;
                }
                long n;
                try {
                    n = Long.parseLong(line, 16);
                } catch (NumberFormatException e) {
                    throw new IOException("bad chunk size");
                }
                if (n == 0) {
                    String t;
                    while ((t = readLine(in)) != null && t.length() > 0) {
                        // 跳过 trailer
                    }
                    eof = true;
                    return false;
                }
                remain = n;
            }
            return true;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            int n = read(one, 0, 1);
            return n < 0 ? -1 : (one[0] & 0xff);
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (!ensure()) {
                return -1;
            }
            int n = in.read(b, off, (int) Math.min((long) len, remain));
            if (n > 0) {
                remain -= n;
                if (remain == 0) {
                    readLine(in);
                }
            }
            return n;
        }
    }
}
