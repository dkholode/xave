package dev.xave.reader;

import java.nio.charset.StandardCharsets;

/**
 * Draws the sync code as a QR code, so another device can scan it with its camera app and paste the text instead of
 * typing it. Only what a sync code needs: one size (version 3, 29 modules square), medium error correction, and byte mode,
 * which fit 42 bytes.
 */
final class SyncQr {
    static final int SIZE = 29;
    private static final int DATA_CODEWORDS = 44;
    private static final int EC_CODEWORDS = 26;
    private static final int ALIGNMENT = 22;

    /** The modules row by row, true for dark. Draw it with a light border at least 4 modules wide. */
    static boolean[][] encode(String text) {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > DATA_CODEWORDS - 2) throw new IllegalArgumentException("Too long for one QR code");
        byte[] data = new byte[DATA_CODEWORDS];
        Bits bits = new Bits(data);
        bits.put(0b0100, 4);
        bits.put(bytes.length, 8);
        for (byte b : bytes) bits.put(b & 0xFF, 8);
        bits.put(0, Math.min(4, DATA_CODEWORDS * 8 - bits.at));
        bits.at = (bits.at + 7) / 8 * 8;
        for (int pad = 0; bits.at < DATA_CODEWORDS * 8; pad ^= 1) bits.put(pad == 0 ? 0xEC : 0x11, 8);
        byte[] codewords = new byte[DATA_CODEWORDS + EC_CODEWORDS];
        System.arraycopy(data, 0, codewords, 0, DATA_CODEWORDS);
        System.arraycopy(remainder(data, divisor(EC_CODEWORDS)), 0, codewords, DATA_CODEWORDS, EC_CODEWORDS);

        boolean[][] modules = new boolean[SIZE][SIZE];
        boolean[][] function = new boolean[SIZE][SIZE];
        drawFunctions(modules, function);
        drawCodewords(modules, function, codewords);
        int best = 0;
        int lowest = Integer.MAX_VALUE;
        for (int mask = 0; mask < 8; mask++) {
            mask(modules, function, mask);
            drawFormat(modules, function, mask);
            int penalty = penalty(modules);
            if (penalty < lowest) { lowest = penalty; best = mask; }
            mask(modules, function, mask);
        }
        mask(modules, function, best);
        drawFormat(modules, function, best);
        return modules;
    }

    private static final class Bits {
        final byte[] bytes;
        int at;

        Bits(byte[] bytes) { this.bytes = bytes; }

        void put(int value, int count) {
            for (int i = count - 1; i >= 0; i--, at++) if ((value >>> i & 1) != 0) bytes[at >>> 3] |= (byte)(0x80 >>> (at & 7));
        }
    }

    private static void set(boolean[][] modules, boolean[][] function, int x, int y, boolean dark) {
        modules[y][x] = dark;
        function[y][x] = true;
    }

    private static void drawFunctions(boolean[][] modules, boolean[][] function) {
        for (int i = 0; i < SIZE; i++) {
            set(modules, function, 6, i, i % 2 == 0);
            set(modules, function, i, 6, i % 2 == 0);
        }
        drawFinder(modules, function, 3, 3);
        drawFinder(modules, function, SIZE - 4, 3);
        drawFinder(modules, function, 3, SIZE - 4);
        for (int dy = -2; dy <= 2; dy++) for (int dx = -2; dx <= 2; dx++)
            set(modules, function, ALIGNMENT + dx, ALIGNMENT + dy, Math.max(Math.abs(dx), Math.abs(dy)) != 1);
        // Reserves the format areas, which drawFormat fills once a mask is chosen.
        drawFormat(modules, function, 0);
    }

    private static void drawFinder(boolean[][] modules, boolean[][] function, int cx, int cy) {
        for (int dy = -4; dy <= 4; dy++) for (int dx = -4; dx <= 4; dx++) {
            int x = cx + dx;
            int y = cy + dy;
            int distance = Math.max(Math.abs(dx), Math.abs(dy));
            if (x >= 0 && x < SIZE && y >= 0 && y < SIZE) set(modules, function, x, y, distance != 2 && distance != 4);
        }
    }

    /** Medium error correction's format bits are 00, so the mask number alone picks the BCH-coded word. */
    private static void drawFormat(boolean[][] modules, boolean[][] function, int mask) {
        int remainder = mask;
        for (int i = 0; i < 10; i++) remainder = remainder << 1 ^ (remainder >>> 9) * 0x537;
        int bits = (mask << 10 | remainder) ^ 0x5412;
        for (int i = 0; i <= 5; i++) set(modules, function, 8, i, bit(bits, i));
        set(modules, function, 8, 7, bit(bits, 6));
        set(modules, function, 8, 8, bit(bits, 7));
        set(modules, function, 7, 8, bit(bits, 8));
        for (int i = 9; i < 15; i++) set(modules, function, 14 - i, 8, bit(bits, i));
        for (int i = 0; i < 8; i++) set(modules, function, SIZE - 1 - i, 8, bit(bits, i));
        for (int i = 8; i < 15; i++) set(modules, function, 8, SIZE - 15 + i, bit(bits, i));
        set(modules, function, 8, SIZE - 8, true);
    }

    private static boolean bit(int value, int i) { return (value >>> i & 1) != 0; }

    /** Places the codewords in two-column strips that zigzag up and down from the bottom right, skipping the timing column. */
    private static void drawCodewords(boolean[][] modules, boolean[][] function, byte[] codewords) {
        int i = 0;
        for (int right = SIZE - 1; right >= 1; right -= 2) {
            if (right == 6) right = 5;
            for (int vertical = 0; vertical < SIZE; vertical++) {
                for (int j = 0; j < 2; j++) {
                    int x = right - j;
                    boolean upward = (right + 1 & 2) == 0;
                    int y = upward ? SIZE - 1 - vertical : vertical;
                    if (!function[y][x] && i < codewords.length * 8) {
                        modules[y][x] = bit(codewords[i >>> 3], 7 - (i & 7));
                        i++;
                    }
                }
            }
        }
    }

    private static void mask(boolean[][] modules, boolean[][] function, int mask) {
        for (int y = 0; y < SIZE; y++) for (int x = 0; x < SIZE; x++) {
            boolean flip;
            switch (mask) {
                case 0: flip = (x + y) % 2 == 0; break;
                case 1: flip = y % 2 == 0; break;
                case 2: flip = x % 3 == 0; break;
                case 3: flip = (x + y) % 3 == 0; break;
                case 4: flip = (x / 3 + y / 2) % 2 == 0; break;
                case 5: flip = x * y % 2 + x * y % 3 == 0; break;
                case 6: flip = (x * y % 2 + x * y % 3) % 2 == 0; break;
                default: flip = ((x + y) % 2 + x * y % 3) % 2 == 0; break;
            }
            if (flip && !function[y][x]) modules[y][x] = !modules[y][x];
        }
    }

    /** The standard's penalty for runs, blocks, finder-like patterns, and an uneven dark share; the lowest scans best. */
    private static int penalty(boolean[][] modules) {
        int penalty = 0;
        int dark = 0;
        for (int a = 0; a < SIZE; a++) {
            for (int pass = 0; pass < 2; pass++) {
                int run = 1;
                int pattern = 0;
                for (int b = 0; b < SIZE; b++) {
                    boolean here = pass == 0 ? modules[a][b] : modules[b][a];
                    if (b > 0 && here == (pass == 0 ? modules[a][b - 1] : modules[b - 1][a])) {
                        if (++run == 5) penalty += 3;
                        else if (run > 5) penalty++;
                    } else run = 1;
                    pattern = (pattern << 1 | (here ? 1 : 0)) & 0x7FF;
                    if (b >= 10 && (pattern == 0b10111010000 || pattern == 0b00001011101)) penalty += 40;
                }
            }
            for (int b = 0; b < SIZE; b++) if (modules[a][b]) dark++;
        }
        for (int y = 0; y < SIZE - 1; y++) for (int x = 0; x < SIZE - 1; x++) {
            boolean color = modules[y][x];
            if (color == modules[y][x + 1] && color == modules[y + 1][x] && color == modules[y + 1][x + 1]) penalty += 3;
        }
        int total = SIZE * SIZE;
        penalty += ((Math.abs(dark * 20 - total * 10) + total - 1) / total - 1) * 10;
        return penalty;
    }

    /** The Reed-Solomon generator polynomial of the given degree, highest term first and its leading 1 left out. */
    static byte[] divisor(int degree) {
        byte[] result = new byte[degree];
        result[degree - 1] = 1;
        int root = 1;
        for (int i = 0; i < degree; i++) {
            for (int j = 0; j < degree; j++) {
                result[j] = (byte)multiply(result[j] & 0xFF, root);
                if (j + 1 < degree) result[j] ^= result[j + 1];
            }
            root = multiply(root, 0x02);
        }
        return result;
    }

    /** The error correction codewords for data. */
    static byte[] remainder(byte[] data, byte[] divisor) {
        byte[] result = new byte[divisor.length];
        for (byte b : data) {
            int factor = (b ^ result[0]) & 0xFF;
            System.arraycopy(result, 1, result, 0, result.length - 1);
            result[result.length - 1] = 0;
            for (int i = 0; i < result.length; i++) result[i] ^= (byte)multiply(divisor[i] & 0xFF, factor);
        }
        return result;
    }

    /** Multiplies in GF(256) with the QR polynomial x^8 + x^4 + x^3 + x^2 + 1. */
    private static int multiply(int x, int y) {
        int z = 0;
        for (int i = 7; i >= 0; i--) {
            z = z << 1 ^ (z >>> 7) * 0x11D;
            z ^= (y >>> i & 1) * x;
        }
        return z;
    }
}
