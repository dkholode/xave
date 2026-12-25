package dev.xave.reader;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.util.function.Function;

/**
 * The first frames of animated images, each drawn once and kept in folder, so opening an article again needn't draw them.
 * A still's name holds its image's size and date, so it lasts only while the image keeps both. Drawing takes no lock: the
 * page reads all its images on a few threads, so stills waiting for each other there would hold up the rest. Two threads
 * drawing the same still only repeat the work.
 */
final class Stills {
    private final File folder;
    private final Function<File, byte[]> draw;

    /** draw returns an image's first frame as a PNG, or null when it can't. */
    Stills(File folder, Function<File, byte[]> draw) { this.folder = folder; this.draw = draw; }

    private File file(File image) {
        return new File(new File(folder, image.getParentFile().getName()), image.getName() + "." + image.length() + "." + image.lastModified());
    }

    boolean has(File image) { return file(image).isFile(); }

    /** The image's first frame, drawn now if it isn't kept, or the image itself, moving, when it can't be drawn. */
    InputStream open(File image) throws IOException {
        File still = file(image);
        try { return new FileInputStream(still); } catch (FileNotFoundException none) { }
        byte[] png = draw.apply(image);
        if (png == null) return new FileInputStream(image);
        still.getParentFile().mkdirs();
        // One of the image it replaced, or one Xave stopped while writing.
        File[] old = still.getParentFile().listFiles((dir, name) -> name.startsWith(image.getName() + "."));
        if (old != null) for (File file : old) file.delete();
        // Without it the next opening only draws the frame again.
        try { DocumentFiles.writeBytes(still, png); } catch (Exception ignored) { }
        return new ByteArrayInputStream(png);
    }

    /** open, but not until the first read, so handing the page a still never waits for one to be drawn. */
    InputStream later(File image) {
        return new InputStream() {
            private InputStream still;

            private InputStream still() throws IOException { return still == null ? still = open(image) : still; }
            @Override public int read() throws IOException { return still().read(); }
            @Override public int read(byte[] bytes, int from, int count) throws IOException { return still().read(bytes, from, count); }
            @Override public void close() throws IOException { if (still != null) still.close(); }
        };
    }

    /** Deletes the stills of articles that are in neither the library nor the trash under root. */
    void removeOrphans(File root) {
        File[] articles = folder.listFiles();
        if (articles != null) for (File article : articles) {
            if (DocumentFiles.exists(root, article.getName() + ".json")) continue;
            File[] files = article.listFiles();
            if (files != null) for (File file : files) file.delete();
            article.delete();
        }
    }
}
