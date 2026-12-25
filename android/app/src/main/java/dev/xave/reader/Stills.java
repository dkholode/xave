package dev.xave.reader;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.util.function.Function;

// No lock: WebView reads a page's images on a few shared threads, so one waiting here would hold up the others.
final class Stills {
    private final File folder;
    private final Function<File, byte[]> drawPng;

    Stills(File folder, Function<File, byte[]> drawPng) { this.folder = folder; this.drawPng = drawPng; }

    private File file(File image) {
        return new File(new File(folder, image.getParentFile().getName()), image.getName() + "." + image.length() + "." + image.lastModified());
    }

    boolean has(File image) { return file(image).isFile(); }

    InputStream open(File image) throws IOException {
        File still = file(image);
        try { return new FileInputStream(still); } catch (FileNotFoundException none) { }
        byte[] png = drawPng.apply(image);
        if (png == null) return new FileInputStream(image);
        still.getParentFile().mkdirs();
        File[] replacedOrUnfinished = still.getParentFile().listFiles((dir, name) -> name.startsWith(image.getName() + "."));
        if (replacedOrUnfinished != null) for (File file : replacedOrUnfinished) file.delete();
        try { DocumentFiles.writeBytes(still, png); } catch (Exception ignored) { }
        return new ByteArrayInputStream(png);
    }

    InputStream openWhenRead(File image) {
        return new InputStream() {
            private InputStream still;

            private InputStream still() throws IOException { return still == null ? still = open(image) : still; }
            @Override public int read() throws IOException { return still().read(); }
            @Override public int read(byte[] bytes, int from, int count) throws IOException { return still().read(bytes, from, count); }
            @Override public void close() throws IOException { if (still != null) still.close(); }
        };
    }

    void removeOrphans(File root) {
        File[] articles = folder.listFiles();
        if (articles != null) for (File article : articles) {
            if (DocumentFiles.inLibraryOrTrash(root, article.getName() + ".json")) continue;
            File[] files = article.listFiles();
            if (files != null) for (File file : files) file.delete();
            article.delete();
        }
    }
}
