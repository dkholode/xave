package dev.xave.reader;

import android.content.Context;
import android.database.ContentObserver;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

/** Android's local storage provider watches the directory only while its child cursor is open. */
final class FolderWatch extends ContentObserver {
    private static final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable refresh;
    private final Executor worker;
    private Cursor cursor;
    private volatile boolean closed;

    FolderWatch(Context context, Executor worker, Supplier<String> folder, Runnable refresh) {
        super(ui);
        this.worker = worker;
        this.refresh = refresh;
        worker.execute(() -> {
            String path = folder.get();
            if (closed || path == null) return;
            try {
                Uri tree = Uri.parse(path);
                Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
                cursor = context.getContentResolver().query(children,
                    new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID}, null, null, null);
                if (cursor != null) cursor.registerContentObserver(this);
            } catch (RuntimeException ignored) {
                // Providers without notifications still get checked on resume and by the scheduled job.
            }
        });
    }

    @Override public void onChange(boolean selfChange) {
        if (closed) return;
        ui.removeCallbacks(refresh);
        ui.postDelayed(refresh, 500);
    }

    void close() {
        closed = true;
        ui.removeCallbacks(refresh);
        worker.execute(() -> { if (cursor != null) cursor.close(); });
    }
}
