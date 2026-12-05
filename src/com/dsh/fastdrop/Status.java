package com.dsh.fastdrop;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/** 传输状态，UI 线程轮询读取。 */
public final class Status {

    public static final int IDLE = 0;
    public static final int BUSY = 1;

    private final Object lock = new Object();
    private int state = IDLE;
    private String name = "";
    private long done;
    private long total = -1;
    private String error = "";
    private String lastDone = "";
    private final ArrayDeque<String[]> recent = new ArrayDeque<String[]>();
    private List<String[]> snapshot = new ArrayList<String[]>();

    public void begin(String fileName, long totalBytes) {
        synchronized (lock) {
            state = BUSY;
            name = fileName;
            done = 0;
            total = totalBytes;
            error = "";
        }
    }

    public void add(long bytes) {
        synchronized (lock) {
            done += bytes;
        }
    }

    public void finish(String n, long size) {
        synchronized (lock) {
            state = IDLE;
            lastDone = n;
            done = size;
            total = size;
            recent.addFirst(new String[]{n, String.valueOf(size)});
            while (recent.size() > 12) {
                recent.removeLast();
            }
            snapshot = new ArrayList<String[]>(recent);
        }
    }

    public void fail(String msg) {
        synchronized (lock) {
            state = IDLE;
            error = msg == null ? "失败" : msg;
        }
    }

    public void clear() {
        synchronized (lock) {
            recent.clear();
            snapshot = new ArrayList<String[]>();
            lastDone = "";
            error = "";
        }
    }

    public List<String[]> recent() {
        synchronized (lock) {
            return snapshot;
        }
    }

    public int state() {
        synchronized (lock) {
            return state;
        }
    }

    public long done() {
        synchronized (lock) {
            return done;
        }
    }

    public long total() {
        synchronized (lock) {
            return total;
        }
    }

    public String currentName() {
        synchronized (lock) {
            return name;
        }
    }

    public String error() {
        synchronized (lock) {
            return error;
        }
    }

    public String lastDone() {
        synchronized (lock) {
            return lastDone;
        }
    }

    public String toJson() {
        StringBuilder sb = new StringBuilder(256);
        int st;
        String nm;
        long dn;
        long tt;
        String err;
        synchronized (lock) {
            st = state;
            nm = name;
            dn = done;
            tt = total;
            err = error;
        }
        sb.append("{\"state\":").append(st);
        sb.append(",\"name\":").append(quote(nm));
        sb.append(",\"done\":").append(dn);
        sb.append(",\"total\":").append(tt);
        sb.append(",\"error\":").append(quote(err));
        sb.append('}');
        return sb.toString();
    }

    public String filesJson() {
        List<String[]> list;
        synchronized (lock) {
            list = snapshot;
        }
        StringBuilder sb = new StringBuilder(256);
        sb.append("{\"files\":[");
        Iterator<String[]> it = list.iterator();
        boolean first = true;
        while (it.hasNext()) {
            String[] f = it.next();
            if (!first) {
                sb.append(',');
            }
            first = false;
            sb.append("{\"n\":").append(quote(f[0])).append(",\"s\":").append(f[1]).append('}');
        }
        sb.append("]}");
        return sb.toString();
    }

    public static String quote(String s) {
        if (s == null) {
            return "\"\"";
        }
        StringBuilder sb = new StringBuilder(s.length() + 8);
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) {
                        sb.append("\\u00").append(Character.forDigit(c >> 4 & 0xf, 16)).append(Character.forDigit(c & 0xf, 16));
                    } else {
                        sb.append(c);
                    }
            }
        }
        sb.append('"');
        return sb.toString();
    }
}
