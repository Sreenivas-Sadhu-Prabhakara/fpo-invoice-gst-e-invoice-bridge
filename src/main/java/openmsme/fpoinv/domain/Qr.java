package openmsme.fpoinv.domain;

import java.io.ByteArrayOutputStream;

/**
 * A small QR Code encoder (ISO/IEC 18004, model 2), byte mode only, at error-correction level M or L. It
 * exists so the tool can print the IRP's signed QR text on the invoice without a library and without
 * sending the text anywhere to be drawn. Ported from the Open MSME freight e-invoice tool's encoder; both
 * are tested module for module against symbols drawn by the segno reference encoder.
 */
public final class Qr {

    public static final int M = 0;
    public static final int L = 1;

    public final int size;
    public final int version;
    public final int level;
    public int mask;
    private final boolean[] mods;
    private boolean[] isFunc;

    private static final int[][] ECC_PER_BLOCK = {
        {0, 10, 16, 26, 18, 24, 16, 18, 22, 22, 26, 30, 22, 22, 24, 24, 28, 28, 26, 26, 26, 26, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28},
        {0, 7, 10, 15, 20, 26, 18, 20, 24, 30, 18, 20, 24, 26, 30, 22, 24, 28, 30, 28, 28, 28, 28, 30, 30, 26, 28, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30},
    };
    private static final int[][] NUM_BLOCKS = {
        {0, 1, 1, 1, 2, 2, 4, 4, 4, 5, 5, 5, 8, 9, 9, 10, 10, 11, 13, 14, 16, 17, 17, 18, 20, 21, 23, 25, 26, 28, 29, 31, 33, 35, 37, 38, 40, 43, 45, 47, 49},
        {0, 1, 1, 1, 1, 1, 2, 2, 2, 2, 4, 4, 4, 4, 4, 6, 6, 6, 6, 7, 8, 8, 9, 9, 10, 12, 12, 12, 13, 14, 15, 16, 17, 18, 19, 19, 20, 21, 22, 24, 25},
    };
    private static final int[] FORMAT_BITS = {0, 1}; // M = 00, L = 01

    /** Reproduces the reference encoder's extra zero byte after a byte-aligned terminator, for the golden test only. */
    static boolean segnoPadQuirk = false;

    private Qr(int version, int level) {
        this.version = version;
        this.level = level;
        this.size = version * 4 + 17;
        this.mods = new boolean[size * size];
        this.isFunc = new boolean[size * size];
    }

    public boolean dark(int x, int y) {
        return mods[y * size + x];
    }

    /** The smallest symbol at level M that holds the data, falling back to L only when M cannot hold it. */
    public static Qr encode(byte[] data) {
        Qr c = encode(data, M, -1);
        return c != null ? c : require(encode(data, L, -1));
    }

    private static Qr require(Qr c) {
        if (c == null) {
            throw new IllegalArgumentException("the text is too long for a QR code");
        }
        return c;
    }

    static int rawDataModules(int ver) {
        int n = (16 * ver + 128) * ver + 64;
        if (ver >= 2) {
            int align = ver / 7 + 2;
            n -= (25 * align - 10) * align - 55;
            if (ver >= 7) {
                n -= 36;
            }
        }
        return n;
    }

    static int dataCodewords(int ver, int lvl) {
        return rawDataModules(ver) / 8 - ECC_PER_BLOCK[lvl][ver] * NUM_BLOCKS[lvl][ver];
    }

    /** Builds a symbol at lvl with the given mask (or the best when -1); null when the data does not fit. */
    static Qr encode(byte[] data, int lvl, int mask) {
        int ver = 0;
        for (int v = 1; v <= 40; v++) {
            int count = v > 9 ? 16 : 8;
            if (4 + count + 8 * data.length <= dataCodewords(v, lvl) * 8) {
                ver = v;
                break;
            }
        }
        if (ver == 0) {
            return null;
        }
        Bits bits = new Bits();
        bits.put(0b0100, 4);
        bits.put(data.length, ver > 9 ? 16 : 8);
        for (byte b : data) {
            bits.put(b & 0xFF, 8);
        }
        int capBits = dataCodewords(ver, lvl) * 8;
        bits.put(0, Math.min(4, capBits - bits.n));
        bits.put(0, (8 - bits.n % 8) % 8);
        if (segnoPadQuirk && bits.n < capBits) {
            bits.put(0, 8);
        }
        for (int pad = 0xEC; bits.n < capBits; pad ^= 0xEC ^ 0x11) {
            bits.put(pad, 8);
        }
        byte[] codewords = bits.bytes(capBits / 8);
        Qr c = new Qr(ver, lvl);
        c.drawFunctionPatterns();
        c.drawCodewords(addEccAndInterleave(codewords, ver, lvl));
        if (mask < 0) {
            int best = Integer.MAX_VALUE;
            for (int m = 0; m < 8; m++) {
                c.applyMask(m);
                c.drawFormatBits(m);
                int p = c.penalty();
                if (p < best) {
                    best = p;
                    mask = m;
                }
                c.applyMask(m);
            }
        }
        c.mask = mask;
        c.applyMask(mask);
        c.drawFormatBits(mask);
        c.isFunc = null;
        return c;
    }

    /** The data codewords before error correction, for the hand-worked test. */
    static byte[] dataCodewordsOf(byte[] data, int lvl) {
        int ver = 1;
        while (4 + (ver > 9 ? 16 : 8) + 8 * data.length > dataCodewords(ver, lvl) * 8) {
            ver++;
        }
        Bits bits = new Bits();
        bits.put(0b0100, 4);
        bits.put(data.length, ver > 9 ? 16 : 8);
        for (byte b : data) {
            bits.put(b & 0xFF, 8);
        }
        int capBits = dataCodewords(ver, lvl) * 8;
        bits.put(0, Math.min(4, capBits - bits.n));
        bits.put(0, (8 - bits.n % 8) % 8);
        for (int pad = 0xEC; bits.n < capBits; pad ^= 0xEC ^ 0x11) {
            bits.put(pad, 8);
        }
        return bits.bytes(capBits / 8);
    }

    private static final class Bits {
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();
        private int cur;
        int n;

        void put(int val, int len) {
            for (int i = len - 1; i >= 0; i--) {
                cur = (cur << 1) | ((val >> i) & 1);
                n++;
                if (n % 8 == 0) {
                    out.write(cur);
                    cur = 0;
                }
            }
        }

        byte[] bytes(int len) {
            byte[] b = out.toByteArray();
            byte[] r = new byte[len];
            System.arraycopy(b, 0, r, 0, Math.min(len, b.length));
            return r;
        }
    }

    private void set(int x, int y, boolean dark) {
        mods[y * size + x] = dark;
        isFunc[y * size + x] = true;
    }

    private void drawFunctionPatterns() {
        int n = size;
        for (int i = 0; i < n; i++) {
            set(6, i, i % 2 == 0);
            set(i, 6, i % 2 == 0);
        }
        int[][] finders = {{3, 3}, {n - 4, 3}, {3, n - 4}};
        for (int[] p : finders) {
            for (int dy = -4; dy <= 4; dy++) {
                for (int dx = -4; dx <= 4; dx++) {
                    int x = p[0] + dx;
                    int y = p[1] + dy;
                    if (x >= 0 && x < n && y >= 0 && y < n) {
                        int d = Math.max(Math.abs(dx), Math.abs(dy));
                        set(x, y, d != 2 && d != 4);
                    }
                }
            }
        }
        int[] pos = alignmentPositions(version);
        int last = pos.length - 1;
        for (int i = 0; i < pos.length; i++) {
            for (int j = 0; j < pos.length; j++) {
                if ((i == 0 && j == 0) || (i == 0 && j == last) || (i == last && j == 0)) {
                    continue;
                }
                for (int dy = -2; dy <= 2; dy++) {
                    for (int dx = -2; dx <= 2; dx++) {
                        set(pos[i] + dx, pos[j] + dy, Math.max(Math.abs(dx), Math.abs(dy)) != 1);
                    }
                }
            }
        }
        drawFormatBits(0);
        if (version >= 7) {
            int rem = version;
            for (int i = 0; i < 12; i++) {
                rem = (rem << 1) ^ ((rem >> 11) * 0x1F25);
            }
            int v = version << 12 | rem;
            for (int i = 0; i < 18; i++) {
                boolean bit = ((v >> i) & 1) == 1;
                int a = n - 11 + i % 3;
                int b = i / 3;
                set(a, b, bit);
                set(b, a, bit);
            }
        }
    }

    private static int[] alignmentPositions(int ver) {
        if (ver == 1) {
            return new int[0];
        }
        int count = ver / 7 + 2;
        int step = (ver * 8 + count * 3 + 5) / (count * 4 - 4) * 2;
        int[] out = new int[count];
        out[0] = 6;
        for (int i = count - 1, p = ver * 4 + 17 - 7; i >= 1; i--, p -= step) {
            out[i] = p;
        }
        return out;
    }

    private void drawFormatBits(int mask) {
        int data = FORMAT_BITS[level] << 3 | mask;
        int rem = data;
        for (int i = 0; i < 10; i++) {
            rem = (rem << 1) ^ ((rem >> 9) * 0x537);
        }
        int bits = (data << 10 | rem) ^ 0x5412;
        int n = size;
        for (int i = 0; i <= 5; i++) {
            set(8, i, bit(bits, i));
        }
        set(8, 7, bit(bits, 6));
        set(8, 8, bit(bits, 7));
        set(7, 8, bit(bits, 8));
        for (int i = 9; i < 15; i++) {
            set(14 - i, 8, bit(bits, i));
        }
        for (int i = 0; i < 8; i++) {
            set(n - 1 - i, 8, bit(bits, i));
        }
        for (int i = 8; i < 15; i++) {
            set(8, n - 15 + i, bit(bits, i));
        }
        set(8, n - 8, true);
    }

    private static boolean bit(int v, int i) {
        return ((v >> i) & 1) == 1;
    }

    private void drawCodewords(byte[] data) {
        int n = size;
        int i = 0;
        for (int right = n - 1; right >= 1; right -= 2) {
            if (right == 6) {
                right = 5;
            }
            for (int vert = 0; vert < n; vert++) {
                for (int j = 0; j < 2; j++) {
                    int x = right - j;
                    int y = ((right + 1) & 2) == 0 ? n - 1 - vert : vert;
                    if (!isFunc[y * n + x] && i < data.length * 8) {
                        mods[y * n + x] = ((data[i >> 3] >> (7 - (i & 7))) & 1) == 1;
                        i++;
                    }
                }
            }
        }
    }

    private void applyMask(int mask) {
        int n = size;
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                boolean inv = switch (mask) {
                    case 0 -> (x + y) % 2 == 0;
                    case 1 -> y % 2 == 0;
                    case 2 -> x % 3 == 0;
                    case 3 -> (x + y) % 3 == 0;
                    case 4 -> (x / 3 + y / 2) % 2 == 0;
                    case 5 -> x * y % 2 + x * y % 3 == 0;
                    case 6 -> (x * y % 2 + x * y % 3) % 2 == 0;
                    default -> ((x + y) % 2 + x * y % 3) % 2 == 0;
                };
                if (inv && !isFunc[y * n + x]) {
                    mods[y * n + x] = !mods[y * n + x];
                }
            }
        }
    }

    private static byte[] addEccAndInterleave(byte[] data, int ver, int lvl) {
        int blocks = NUM_BLOCKS[lvl][ver];
        int eccLen = ECC_PER_BLOCK[lvl][ver];
        int raw = rawDataModules(ver) / 8;
        int shortBlocks = blocks - raw % blocks;
        int shortLen = raw / blocks;
        byte[] div = rsDivisor(eccLen);
        byte[][] all = new byte[blocks][];
        int k = 0;
        for (int i = 0; i < blocks; i++) {
            int l = shortLen - eccLen + (i >= shortBlocks ? 1 : 0);
            byte[] dat = new byte[l];
            System.arraycopy(data, k, dat, 0, l);
            k += l;
            byte[] ecc = rsRemainder(dat, div);
            byte[] blk = new byte[shortLen + 1];
            System.arraycopy(dat, 0, blk, 0, l);
            // a short block gets a placeholder byte so every block is the same length; it is skipped below
            System.arraycopy(ecc, 0, blk, i < shortBlocks ? l + 1 : l, eccLen);
            all[i] = blk;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int i = 0; i < all[0].length; i++) {
            for (int j = 0; j < blocks; j++) {
                if (i != shortLen - eccLen || j >= shortBlocks) {
                    out.write(all[j][i]);
                }
            }
        }
        return out.toByteArray();
    }

    private static byte[] rsDivisor(int degree) {
        byte[] res = new byte[degree];
        res[degree - 1] = 1;
        int root = 1;
        for (int i = 0; i < degree; i++) {
            for (int j = 0; j < res.length; j++) {
                res[j] = (byte) gfMul(res[j] & 0xFF, root);
                if (j + 1 < res.length) {
                    res[j] ^= res[j + 1];
                }
            }
            root = gfMul(root, 2);
        }
        return res;
    }

    private static byte[] rsRemainder(byte[] data, byte[] div) {
        byte[] res = new byte[div.length];
        for (byte b : data) {
            int f = (b ^ res[0]) & 0xFF;
            System.arraycopy(res, 1, res, 0, res.length - 1);
            res[res.length - 1] = 0;
            for (int i = 0; i < res.length; i++) {
                res[i] ^= (byte) gfMul(div[i] & 0xFF, f);
            }
        }
        return res;
    }

    private static int gfMul(int x, int y) {
        int z = 0;
        for (int i = 7; i >= 0; i--) {
            z = (z << 1) ^ ((z >> 7) * 0x11D);
            z ^= ((y >> i) & 1) * x;
        }
        return z & 0xFF;
    }

    private int penalty() {
        int n = size;
        int res = 0;
        for (int y = 0; y < n; y++) {
            res += line(y, true);
        }
        for (int x = 0; x < n; x++) {
            res += line(x, false);
        }
        int darkCount = 0;
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                boolean d = dark(x, y);
                if (d) {
                    darkCount++;
                }
                if (x < n - 1 && y < n - 1 && d == dark(x + 1, y) && d == dark(x, y + 1) && d == dark(x + 1, y + 1)) {
                    res += 3;
                }
            }
        }
        int total = n * n;
        res += ((Math.abs(darkCount * 20 - total * 10) + total - 1) / total - 1) * 10;
        return res;
    }

    private int line(int idx, boolean row) {
        int n = size;
        int res = 0;
        boolean color = false;
        int run = 0;
        int[] hist = new int[7];
        for (int i = 0; i < n; i++) {
            boolean d = row ? dark(i, idx) : dark(idx, i);
            if (d == color) {
                run++;
                if (run == 5) {
                    res += 3;
                } else if (run > 5) {
                    res++;
                }
                continue;
            }
            addHistory(run, hist, n);
            if (!color) {
                res += countFinder(hist) * 40;
            }
            color = d;
            run = 1;
        }
        if (color) {
            addHistory(run, hist, n);
            run = 0;
        }
        run += n;
        addHistory(run, hist, n);
        res += countFinder(hist) * 40;
        return res;
    }

    private static void addHistory(int run, int[] h, int size) {
        if (h[0] == 0) {
            run += size;
        }
        System.arraycopy(h, 0, h, 1, 6);
        h[0] = run;
    }

    private static int countFinder(int[] h) {
        int n = h[1];
        boolean core = n > 0 && h[2] == n && h[3] == n * 3 && h[4] == n && h[5] == n;
        int out = 0;
        if (core && h[0] >= n * 4 && h[6] >= n) {
            out++;
        }
        if (core && h[6] >= n * 4 && h[0] >= n) {
            out++;
        }
        return out;
    }

    /** The symbol as SVG with a four-module quiet zone, one path, sharp at any print size. */
    public String svg() {
        StringBuilder b = new StringBuilder();
        int q = size + 8;
        b.append("<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 ").append(q).append(' ').append(q)
                .append("\" shape-rendering=\"crispEdges\" role=\"img\" aria-label=\"e-invoice QR code\"><rect width=\"100%\" height=\"100%\" fill=\"#fff\"/><path fill=\"#000\" d=\"");
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                if (dark(x, y)) {
                    b.append('M').append(x + 4).append(' ').append(y + 4).append("h1v1h-1z");
                }
            }
        }
        return b.append("\"/></svg>").toString();
    }
}
