package dev.xave.reader;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * What decoding an article's images found, kept in a file so opening the article again needn't decode them. An entry
 * holds only while its image keeps the size and date it had.
 */
final class ImageSizes {
    static final class Size {
        final int width, height;
        /** The factor that whitens the image's paper, or 0 when it wasn't measured. */
        final float lift;

        Size(int width, int height, float lift) { this.width = width; this.height = height; this.lift = lift; }
    }

    private final File file;
    private JSONObject sizes;
    private boolean changed;

    ImageSizes(File file) {
        this.file = file;
        try { sizes = new JSONObject(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8)); }
        catch (Exception none) { sizes = new JSONObject(); }
    }

    /** The image's size, or null when it isn't known or, with lift set, its lift isn't. */
    Size get(File image, boolean lift) {
        JSONArray kept = sizes.optJSONArray(image.getName());
        if (kept == null || kept.optLong(0) != image.length() || kept.optLong(1) != image.lastModified()) return null;
        Size size = new Size(kept.optInt(2), kept.optInt(3), (float) kept.optDouble(4));
        return lift && size.lift == 0 ? null : size;
    }

    void put(File image, Size size) {
        try {
            sizes.put(image.getName(), new JSONArray().put(image.length()).put(image.lastModified())
                .put(size.width).put(size.height).put((double) size.lift));
            changed = true;
        } catch (JSONException impossible) { }
    }

    void save() {
        if (!changed) return;
        file.getParentFile().mkdirs();
        // Without it the next opening only takes longer.
        try { DocumentFiles.writeAtomic(file, sizes.toString()); } catch (Exception ignored) { }
    }
}
