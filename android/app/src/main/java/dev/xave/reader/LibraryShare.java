package dev.xave.reader;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.file.Files;
import java.util.UUID;

/** Only the app chosen in Android's share sheet gets a temporary read grant for this copy. */
public final class LibraryShare extends ContentProvider {
    static final long LIFETIME = 60 * 60 * 1000L;

    static File create(Context context) {
        return create(context, "zip");
    }

    /** A copy of a figure's image to send to one app. */
    static Uri image(Context context, File image) throws IOException {
        File copy = create(context, image.getName().substring(image.getName().lastIndexOf('.') + 1));
        Files.copy(image.toPath(), copy.toPath());
        return uri(context, copy);
    }

    private static File create(Context context, String extension) {
        File directory = new File(context.getCacheDir(), "transfers");
        directory.mkdirs();
        File[] files = directory.listFiles();
        if (files != null) for (File file : files) {
            if (System.currentTimeMillis() - file.lastModified() >= LIFETIME) file.delete();
        }
        return new File(directory, UUID.randomUUID() + "." + extension);
    }

    static Uri uri(Context context, File file) {
        return new Uri.Builder().scheme("content").authority(context.getPackageName() + ".transfer")
            .appendPath(file.getName()).build();
    }

    private File resolve(Uri uri) {
        String name = uri.getLastPathSegment();
        if (name == null || !name.matches("[0-9a-f-]{36}\\.(zip|" + ReaderDocument.IMAGE_TYPES + ")")) return null;
        File file = new File(new File(getContext().getCacheDir(), "transfers"), name);
        if (!uri.equals(uri(getContext(), file)) || !file.isFile()
                || System.currentTimeMillis() - file.lastModified() >= LIFETIME) return null;
        return file;
    }

    @Override public boolean onCreate() { return true; }
    @Override public String getType(Uri uri) {
        String name = uri.getLastPathSegment();
        return name != null && name.matches("[0-9a-f-]{36}\\.(" + ReaderDocument.IMAGE_TYPES + ")") ? ReaderDocument.fileType(name) : "application/zip";
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File file = resolve(uri);
        if (file == null || !"r".equals(mode)) throw new FileNotFoundException();
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public Cursor query(Uri uri, String[] columns, String selection, String[] args, String sort) {
        File file = resolve(uri);
        if (columns == null) columns = new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        MatrixCursor cursor = new MatrixCursor(columns);
        if (file == null) return cursor;
        MatrixCursor.RowBuilder row = cursor.newRow();
        for (String column : columns) {
            if (OpenableColumns.DISPLAY_NAME.equals(column)) row.add(file.getName().endsWith(".zip") ? "xave-library.zip"
                : "xave-figure" + file.getName().substring(file.getName().lastIndexOf('.')));
            else if (OpenableColumns.SIZE.equals(column)) row.add(file.length());
            else row.add(null);
        }
        return cursor;
    }

    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String selection, String[] args) { throw new UnsupportedOperationException(); }
}
