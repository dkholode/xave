package dev.xave.reader;

import java.util.Arrays;

/**
 * Diagrams drawn on off-white paper, such as beige #F6F5F0, show that paper as a grey slab on e-ink.
 * This finds how much to brighten such an image so its paper turns white like the page around it.
 */
final class ImagePaper {
    // Paper must be this light and this close to neutral grey, so tinted and dark backgrounds keep their color.
    private static final int MIN_PAPER = 224;
    private static final int MAX_TINT = 12;
    private static final int TOLERANCE = 12;

    /**
     * The brightness factor that turns the paper white, or 1 to leave the image as it is. pixels are ARGB, row by row,
     * usually a downsampled copy. Paper must fill 90% of the edge and half the image, which photos rarely do.
     */
    static float lift(int[] pixels, int width, int height) {
        if (width < 3 || height < 3 || pixels.length != width * height) return 1;
        // A transparent image already shows the page through it.
        for (int pixel : pixels) if (pixel >>> 24 != 0xFF) return 1;
        int[] edge = new int[2 * width + 2 * (height - 2)];
        int n = 0;
        for (int x = 0; x < width; ++x) { edge[n++] = pixels[x]; edge[n++] = pixels[(height - 1) * width + x]; }
        for (int y = 1; y < height - 1; ++y) { edge[n++] = pixels[y * width]; edge[n++] = pixels[y * width + width - 1]; }
        int r = median(edge, 16), g = median(edge, 8), b = median(edge, 0);
        int low = Math.min(r, Math.min(g, b)), high = Math.max(r, Math.max(g, b));
        if (low < MIN_PAPER || high - low > MAX_TINT) return 1;
        if (share(edge, r, g, b) < 0.9 || share(pixels, r, g, b) < 0.5) return 1;
        return 255f / low;
    }

    private static int median(int[] pixels, int shift) {
        int[] channel = new int[pixels.length];
        for (int i = 0; i < pixels.length; ++i) channel[i] = pixels[i] >> shift & 0xFF;
        Arrays.sort(channel);
        return channel[channel.length / 2];
    }

    private static double share(int[] pixels, int r, int g, int b) {
        int near = 0;
        for (int pixel : pixels) {
            if (Math.abs((pixel >> 16 & 0xFF) - r) <= TOLERANCE && Math.abs((pixel >> 8 & 0xFF) - g) <= TOLERANCE
                    && Math.abs((pixel & 0xFF) - b) <= TOLERANCE) ++near;
        }
        return (double) near / pixels.length;
    }
}
