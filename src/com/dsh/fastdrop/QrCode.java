package com.dsh.fastdrop;

import java.io.UnsupportedEncodingException;
import java.util.Arrays;

/**
 * 极简二维码编码器（字节模式 / 纠错等级 M / 版本 1-10）。
 * 纯 Java、无依赖，4.4 的 Dalvik 也能跑；只用来把局域网地址画到电视上。
 */
public final class QrCode {

    /** 各版本（1-10）在 ECC=M 下的数据码字总数。 */
    private static final int[] DATA_CW = {0, 16, 28, 44, 64, 86, 108, 124, 154, 182, 216};
    /** 每块的纠错码字数。 */
    private static final int[] ECC_PER_BLOCK = {0, 10, 16, 26, 18, 24, 16, 18, 22, 22, 26};
    /** {块数1, 每块数据1, 块数2, 每块数据2}。 */
    private static final int[][] BLOCKS = {
            null,
            {1, 16, 0, 0},
            {1, 28, 0, 0},
            {1, 44, 0, 0},
            {2, 32, 0, 0},
            {2, 43, 0, 0},
            {4, 27, 0, 0},
            {4, 31, 0, 0},
            {2, 38, 2, 39},
            {3, 36, 2, 37},
            {4, 43, 1, 44},
    };
    /** 校正图形中心坐标。 */
    private static final int[][] ALIGN = {
            null,
            {},
            {6, 18},
            {6, 22},
            {6, 26},
            {6, 30},
            {6, 34},
            {6, 22, 38},
            {6, 24, 42},
            {6, 26, 46},
            {6, 28, 50},
    };
    /** 版本 7 起的版本信息位。 */
    private static final int[] VERSION_BITS = {0, 0, 0, 0, 0, 0, 0, 0x07C94, 0x085BC, 0x09A99, 0x0A4D3};

    private static final int[] EXP = new int[512];
    private static final int[] LOG = new int[256];

    static {
        int x = 1;
        for (int i = 0; i < 255; i++) {
            EXP[i] = x;
            LOG[x] = i;
            x <<= 1;
            if (x >= 256) {
                x ^= 0x11D;
            }
        }
        for (int i = 255; i < 512; i++) {
            EXP[i] = EXP[i - 255];
        }
    }

    private final int version;
    private final int size;
    private final boolean[][] modules;

    private QrCode(int version, boolean[][] modules) {
        this.version = version;
        this.size = modules.length;
        this.modules = modules;
    }

    public int size() {
        return size;
    }

    public int version() {
        return version;
    }

    public boolean get(int x, int y) {
        return modules[y][x];
    }

    public boolean[][] modules() {
        return modules;
    }

    public static QrCode encode(String text) {
        byte[] data = utf8(text);
        return build(data, pickVersion(data.length), -1);
    }

    /** 仅供测试比对：锁定版本与掩码。 */
    public static QrCode encodeExact(String text, int version, int mask) {
        return build(utf8(text), version, mask);
    }

    private static byte[] utf8(String s) {
        try {
            return s.getBytes("UTF-8");
        } catch (UnsupportedEncodingException e) {
            return s.getBytes();
        }
    }

    private static int pickVersion(int len) {
        for (int v = 1; v <= 10; v++) {
            int capacity = DATA_CW[v] * 8;
            int need = 4 + (v <= 9 ? 8 : 16) + len * 8;
            if (need <= capacity) {
                return v;
            }
        }
        throw new IllegalArgumentException("内容过长，无法生成二维码");
    }

    /** 生成数据码字 + 纠错码字并交织。 */
    private static Bits codewords(byte[] data, int version) {
            int capacityBits = DATA_CW[version] * 8;

            Bits bb = new Bits();
            bb.append(0x4, 4);
            bb.append(data.length, version <= 9 ? 8 : 16);
            for (byte b : data) {
                bb.append(b & 0xff, 8);
            }
            int term = Math.min(4, capacityBits - bb.length());
            bb.append(0, term);
            while (bb.length() % 8 != 0) {
                bb.appendBit(0);
            }
            int pad = 0xEC;
            while (bb.length() < capacityBits) {
                bb.append(pad, 8);
                pad = pad == 0xEC ? 0x11 : 0xEC;
            }
            byte[] codewords = bb.toBytes();

            int[] blocks = BLOCKS[version];
            int nb1 = blocks[0], db1 = blocks[1], nb2 = blocks[2], db2 = blocks[3];
            int eccLen = ECC_PER_BLOCK[version];
            int totalBlocks = nb1 + nb2;

            byte[][] dataBlocks = new byte[totalBlocks][];
            int off = 0;
            for (int i = 0; i < nb1; i++) {
                dataBlocks[i] = Arrays.copyOfRange(codewords, off, off + db1);
                off += db1;
            }
            for (int i = 0; i < nb2; i++) {
                dataBlocks[nb1 + i] = Arrays.copyOfRange(codewords, off, off + db2);
                off += db2;
            }
            byte[][] eccBlocks = new byte[totalBlocks][];
            for (int i = 0; i < totalBlocks; i++) {
                eccBlocks[i] = rsEncode(dataBlocks[i], eccLen);
            }

            Bits out = new Bits();
            int maxData = Math.max(db1, db2);
            for (int i = 0; i < maxData; i++) {
                for (int b = 0; b < totalBlocks; b++) {
                    if (i < dataBlocks[b].length) {
                        out.append(dataBlocks[b][i] & 0xff, 8);
                    }
                }
            }
            for (int i = 0; i < eccLen; i++) {
                for (int b = 0; b < totalBlocks; b++) {
                    out.append(eccBlocks[b][i] & 0xff, 8);
                }
            }
        return out;
    }

    /** 仅供测试：返回交织后的码字。 */
    public static byte[] debugCodewords(String text, int version) {
        Bits b = codewords(utf8(text), version);
        return b.toBytes();
    }

    static boolean[][] lastFunctionMap;

    public static boolean[][] debugFunctionMap() {
        return lastFunctionMap;
    }

    private static QrCode build(byte[] data, int version, int forcedMask) {
        Bits out = codewords(data, version);

        int size = version * 4 + 17;
        boolean[][] m = new boolean[size][size];
        boolean[][] fn = new boolean[size][size];

        for (int i = 0; i < size; i++) {
            setFn(m, fn, i, 6, i % 2 == 0);
            setFn(m, fn, 6, i, i % 2 == 0);
        }
        drawFinder(m, fn, 3, 3);
        drawFinder(m, fn, size - 4, 3);
        drawFinder(m, fn, 3, size - 4);
        int[] centers = ALIGN[version];
        for (int i = 0; i < centers.length; i++) {
            for (int j = 0; j < centers.length; j++) {
                int cx = centers[j], cy = centers[i];
                if ((cx == 6 && cy == 6) || (cx == 6 && cy == centers[centers.length - 1])
                        || (cx == centers[centers.length - 1] && cy == 6)) {
                    continue;
                }
                drawAlignment(m, fn, cx, cy);
            }
        }
        drawFormat(m, fn, 0);
        drawVersion(m, fn);

        lastFunctionMap = fn;
        placeData(m, fn, out);

        boolean[][] best = null;
        int bestPenalty = Integer.MAX_VALUE;
        int maskStart = forcedMask < 0 ? 0 : forcedMask;
        int maskEnd = forcedMask < 0 ? 7 : forcedMask;
        for (int mask = maskStart; mask <= maskEnd; mask++) {
            boolean[][] test = copy(m);
            applyMask(test, fn, mask);
            drawFormat(test, fn, mask);
            int p = penalty(test);
            if (p < bestPenalty) {
                bestPenalty = p;
                best = test;
            }
        }
        return new QrCode(version, best);
    }

    private static boolean[][] copy(boolean[][] src) {
        boolean[][] d = new boolean[src.length][];
        for (int i = 0; i < src.length; i++) {
            d[i] = Arrays.copyOf(src[i], src[i].length);
        }
        return d;
    }

    private static void setFn(boolean[][] m, boolean[][] fn, int x, int y, boolean dark) {
        m[y][x] = dark;
        fn[y][x] = true;
    }

    private static void drawFinder(boolean[][] m, boolean[][] fn, int cx, int cy) {
        int size = m.length;
        for (int dy = -4; dy <= 4; dy++) {
            for (int dx = -4; dx <= 4; dx++) {
                int dist = Math.max(Math.abs(dx), Math.abs(dy));
                int x = cx + dx, y = cy + dy;
                if (x >= 0 && x < size && y >= 0 && y < size) {
                    setFn(m, fn, x, y, dist != 2 && dist != 4);
                }
            }
        }
    }

    private static void drawAlignment(boolean[][] m, boolean[][] fn, int cx, int cy) {
        for (int dy = -2; dy <= 2; dy++) {
            for (int dx = -2; dx <= 2; dx++) {
                setFn(m, fn, cx + dx, cy + dy, Math.max(Math.abs(dx), Math.abs(dy)) != 1);
            }
        }
    }

    private static void drawFormat(boolean[][] m, boolean[][] fn, int mask) {
        int size = m.length;
        int data = (0b00 << 3) | mask; // ECC = M
        int rem = data;
        for (int i = 0; i < 10; i++) {
            rem = (rem << 1) ^ (((rem >>> 9) & 1) * 0x537);
        }
        int bits = ((data << 10) | rem) ^ 0x5412;

        for (int i = 0; i <= 5; i++) {
            setFn(m, fn, 8, i, bit(bits, i));
        }
        setFn(m, fn, 8, 7, bit(bits, 6));
        setFn(m, fn, 8, 8, bit(bits, 7));
        setFn(m, fn, 7, 8, bit(bits, 8));
        for (int i = 9; i < 15; i++) {
            setFn(m, fn, 14 - i, 8, bit(bits, i));
        }
        for (int i = 0; i < 8; i++) {
            setFn(m, fn, size - 1 - i, 8, bit(bits, i));
        }
        for (int i = 8; i < 15; i++) {
            setFn(m, fn, 8, size - 15 + i, bit(bits, i));
        }
        setFn(m, fn, 8, size - 8, true);
    }

    private static void drawVersion(boolean[][] m, boolean[][] fn) {
        int version = (m.length - 17) / 4;
        if (version < 7) {
            return;
        }
        int bits = VERSION_BITS[version];
        int size = m.length;
        for (int i = 0; i < 18; i++) {
            boolean b = bit(bits, i);
            int a = size - 11 + i % 3;
            int c = i / 3;
            setFn(m, fn, a, c, b);
            setFn(m, fn, c, a, b);
        }
    }

    private static void placeData(boolean[][] m, boolean[][] fn, Bits data) {
        int size = m.length;
        int total = data.length();
        int index = 0;
        for (int right = size - 1; right >= 1; right -= 2) {
            if (right == 6) {
                right = 5;
            }
            for (int vert = 0; vert < size; vert++) {
                for (int j = 0; j < 2; j++) {
                    int x = right - j;
                    boolean upward = ((right + 1) & 2) == 0;
                    int y = upward ? size - 1 - vert : vert;
                    if (!fn[y][x] && index < total) {
                        m[y][x] = data.get(index);
                        index++;
                    }
                }
            }
        }
    }

    private static void applyMask(boolean[][] m, boolean[][] fn, int mask) {
        int size = m.length;
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                if (fn[y][x]) {
                    continue;
                }
                boolean invert;
                switch (mask) {
                    case 0: invert = (x + y) % 2 == 0; break;
                    case 1: invert = y % 2 == 0; break;
                    case 2: invert = x % 3 == 0; break;
                    case 3: invert = (x + y) % 3 == 0; break;
                    case 4: invert = (y / 2 + x / 3) % 2 == 0; break;
                    case 5: invert = (x * y) % 2 + (x * y) % 3 == 0; break;
                    case 6: invert = ((x * y) % 2 + (x * y) % 3) % 2 == 0; break;
                    default: invert = ((x + y) % 2 + (x * y) % 3) % 2 == 0; break;
                }
                if (invert) {
                    m[y][x] = !m[y][x];
                }
            }
        }
    }

    private static int penalty(boolean[][] m) {
        int size = m.length;
        int result = 0;

        // 规则 1：连续同色 >= 5
        for (int y = 0; y < size; y++) {
            int run = 1;
            for (int x = 1; x < size; x++) {
                if (m[y][x] == m[y][x - 1]) {
                    run++;
                } else {
                    if (run >= 5) {
                        result += 3 + (run - 5);
                    }
                    run = 1;
                }
            }
            if (run >= 5) {
                result += 3 + (run - 5);
            }
        }
        for (int x = 0; x < size; x++) {
            int run = 1;
            for (int y = 1; y < size; y++) {
                if (m[y][x] == m[y - 1][x]) {
                    run++;
                } else {
                    if (run >= 5) {
                        result += 3 + (run - 5);
                    }
                    run = 1;
                }
            }
            if (run >= 5) {
                result += 3 + (run - 5);
            }
        }

        // 规则 2：2x2 同色
        for (int y = 0; y < size - 1; y++) {
            for (int x = 0; x < size - 1; x++) {
                boolean c = m[y][x];
                if (c == m[y][x + 1] && c == m[y + 1][x] && c == m[y + 1][x + 1]) {
                    result += 3;
                }
            }
        }

        // 规则 3：1:1:3:1:1 图案
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size - 10; x++) {
                if (pattern(m, x, y, true)) {
                    result += 40;
                }
            }
        }
        for (int x = 0; x < size; x++) {
            for (int y = 0; y < size - 10; y++) {
                if (pattern(m, x, y, false)) {
                    result += 40;
                }
            }
        }

        // 规则 4：黑白比例
        int dark = 0;
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                if (m[y][x]) {
                    dark++;
                }
            }
        }
        int total = size * size;
        int k = Math.abs(dark * 20 - total * 10) / total;
        result += k * 10;
        return result;
    }

    private static boolean pattern(boolean[][] m, int x, int y, boolean horizontal) {
        int[] seq = {1, 0, 1, 1, 1, 0, 1, 0, 0, 0, 0};
        int[] rev = {0, 0, 0, 0, 1, 0, 1, 1, 1, 0, 1};
        boolean ok1 = true, ok2 = true;
        for (int i = 0; i < 11; i++) {
            boolean v = horizontal ? m[y][x + i] : m[y + i][x];
            if (v != (seq[i] == 1)) {
                ok1 = false;
            }
            if (v != (rev[i] == 1)) {
                ok2 = false;
            }
        }
        return ok1 || ok2;
    }

    private static boolean bit(int value, int index) {
        return ((value >>> index) & 1) != 0;
    }

    private static byte[] rsEncode(byte[] data, int eccLen) {
        int[] gen = generator(eccLen);
        byte[] ecc = new byte[eccLen];
        for (int i = 0; i < data.length; i++) {
            int factor = (data[i] & 0xff) ^ (ecc[0] & 0xff);
            System.arraycopy(ecc, 1, ecc, 0, eccLen - 1);
            ecc[eccLen - 1] = 0;
            for (int j = 0; j < eccLen; j++) {
                ecc[j] ^= (byte) gfMul(gen[j + 1], factor);
            }
        }
        return ecc;
    }

    private static int[] generator(int degree) {
        int[] poly = {1};
        for (int i = 0; i < degree; i++) {
            int root = EXP[i];
            int[] next = new int[poly.length + 1];
            for (int j = 0; j < poly.length; j++) {
                next[j] ^= poly[j];
                next[j + 1] ^= gfMul(poly[j], root);
            }
            poly = next;
        }
        return poly;
    }

    private static int gfMul(int a, int b) {
        if (a == 0 || b == 0) {
            return 0;
        }
        return EXP[LOG[a] + LOG[b]];
    }

    private static final class Bits {
        private byte[] buf = new byte[64];
        private int len;

        void append(int value, int count) {
            for (int i = count - 1; i >= 0; i--) {
                appendBit((value >>> i) & 1);
            }
        }

        void appendBit(int b) {
            if (len / 8 >= buf.length) {
                byte[] n = new byte[buf.length * 2];
                System.arraycopy(buf, 0, n, 0, buf.length);
                buf = n;
            }
            if (b != 0) {
                buf[len / 8] |= (byte) (0x80 >>> (len % 8));
            }
            len++;
        }

        int length() {
            return len;
        }

        boolean get(int i) {
            return ((buf[i / 8] >>> (7 - i % 8)) & 1) != 0;
        }

        byte[] toBytes() {
            return Arrays.copyOf(buf, len / 8);
        }
    }
}
