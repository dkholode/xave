package dev.xave.reader;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

public final class SyncQrTest {
    private static byte[] bytes(int... values) {
        byte[] bytes = new byte[values.length];
        for (int i = 0; i < values.length; i++) bytes[i] = (byte)values[i];
        return bytes;
    }

    @Test public void errorCorrectionMatchesTheStandardsWorkedExample() {
        // ISO/IEC 18004's "01234567" in a version 1-M symbol: its 16 data codewords and the 10 that correct them.
        byte[] data = bytes(16, 32, 12, 86, 97, 128, 236, 17, 236, 17, 236, 17, 236, 17, 236, 17);
        assertArrayEquals(bytes(165, 36, 212, 193, 237, 54, 199, 135, 44, 85), SyncQr.remainder(data, SyncQr.divisor(10)));
    }

    @Test public void aCodeDrawsWithThreeFinderPatternsAndTheFormatWordTwice() {
        boolean[][] modules = SyncQr.encode("AAAA-AAAA-AAAA-AAAA-AAAA-AAAA-AAG7");
        assertEquals(SyncQr.SIZE, modules.length);
        String finder = "1111111" + "1000001" + "1011101" + "1011101" + "1011101" + "1000001" + "1111111";
        assertEquals(finder, square(modules, 0, 0));
        assertEquals(finder, square(modules, SyncQr.SIZE - 7, 0));
        assertEquals(finder, square(modules, 0, SyncQr.SIZE - 7));
        StringBuilder first = new StringBuilder();
        StringBuilder second = new StringBuilder();
        for (int i = 0; i <= 5; i++) first.append(dark(modules, 8, i));
        first.append(dark(modules, 8, 7)).append(dark(modules, 8, 8)).append(dark(modules, 7, 8));
        for (int i = 9; i < 15; i++) first.append(dark(modules, 14 - i, 8));
        for (int i = 0; i < 8; i++) second.append(dark(modules, SyncQr.SIZE - 1 - i, 8));
        for (int i = 8; i < 15; i++) second.append(dark(modules, 8, SyncQr.SIZE - 15 + i));
        assertEquals(first.toString(), second.toString());
        // Bits 13 and 14 hold the error correction level. Medium is 00, and masking with 0x5412 makes bit 13 0 and bit 14 1.
        assertEquals("01", first.substring(13));
    }

    private static String square(boolean[][] modules, int left, int top) {
        StringBuilder text = new StringBuilder();
        for (int y = top; y < top + 7; y++) for (int x = left; x < left + 7; x++) text.append(dark(modules, x, y));
        return text.toString();
    }

    private static char dark(boolean[][] modules, int x, int y) { return modules[y][x] ? '1' : '0'; }
}
