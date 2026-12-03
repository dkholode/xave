package dev.xave.reader;

import static org.junit.Assert.assertEquals;

import java.util.Arrays;
import java.util.Random;
import org.junit.Test;

public final class ImagePaperTest {
    private static final int W = 40, H = 20;
    private static final int BEIGE = 0xFFF6F5F0;

    private static int rgb(int r, int g, int b) { return 0xFF000000 | r << 16 | g << 8 | b; }

    /** A diagram: paper everywhere, with a dark box over the given share of the width and the middle half of the height. */
    private static int[] diagram(int paper, double boxWidth) {
        int[] pixels = new int[W * H];
        Arrays.fill(pixels, paper);
        for (int y = H / 4; y < H * 3 / 4; ++y) {
            for (int x = 2; x < 2 + (int) (W * boxWidth); ++x) pixels[y * W + x] = rgb(30, 60, 200);
        }
        return pixels;
    }

    @Test public void beigePaperTurnsWhite() {
        assertEquals(255f / 240, ImagePaper.lift(diagram(BEIGE, 0.5), W, H), 1e-6);
    }

    @Test public void whitePaperStaysAsIs() {
        assertEquals(1f, ImagePaper.lift(diagram(0xFFFFFFFF, 0.5), W, H), 0f);
    }

    @Test public void tintedAndDarkPaperKeepTheirColor() {
        assertEquals("Pale blue paper was whitened", 1f, ImagePaper.lift(diagram(rgb(230, 240, 255), 0.5), W, H), 0f);
        assertEquals("Grey paper was whitened", 1f, ImagePaper.lift(diagram(rgb(200, 200, 200), 0.5), W, H), 0f);
        assertEquals("Black paper was whitened", 1f, ImagePaper.lift(diagram(rgb(17, 17, 17), 0.5), W, H), 0f);
    }

    /** A bright, noisy photo, optionally inside a beige frame two pixels wide. */
    private static int[] photo(boolean framed) {
        Random random = new Random(7);
        int[] pixels = new int[W * H];
        for (int y = 0; y < H; ++y) {
            for (int x = 0; x < W; ++x) {
                boolean frame = framed && (x < 2 || y < 2 || x >= W - 2 || y >= H - 2);
                pixels[y * W + x] = frame ? BEIGE : rgb(200 + random.nextInt(56), 200 + random.nextInt(56), 200 + random.nextInt(56));
            }
        }
        return pixels;
    }

    @Test public void photosStayAsTheyAre() {
        assertEquals(1f, ImagePaper.lift(photo(false), W, H), 0f);
    }

    @Test public void aPhotoInABeigeFrameStaysAsItIs() {
        assertEquals(1f, ImagePaper.lift(photo(true), W, H), 0f);
    }

    @Test public void transparentImagesStayAsTheyAre() {
        int[] pixels = diagram(BEIGE, 0.5);
        pixels[W * H / 2] = 0x00F6F5F0;
        assertEquals(1f, ImagePaper.lift(pixels, W, H), 0f);
    }
}
