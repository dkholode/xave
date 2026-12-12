package dev.xave.reader;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.widget.Toast;
import java.io.InputStream;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public final class InboxJob extends JobService {
    private static final int REQUEST = 73;
    private static final int ID = 33;
    private static final ExecutorService worker = Executors.newSingleThreadExecutor();
    private Future<?> pending;

    private static SharedPreferences prefs(Context context) { return context.getSharedPreferences("inbox", 0); }
    static String folder(Context context) { return prefs(context).getString("folder", null); }

    static void show(MainActivity activity) {
        String folder = folder(activity);
        AlertDialog.Builder dialog = new AlertDialog.Builder(activity).setTitle("Desktop inbox").setNegativeButton("Close", null);
        if (folder == null) {
            dialog.setMessage("Choose the Xave Inbox folder copied from your computer. Xave imports new ZIPs when you open the app and about once an hour. These files are unencrypted. Xave leaves them in place.")
                .setPositiveButton("Choose folder", (d,w) -> activity.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION), REQUEST));
        } else {
            dialog.setMessage("Xave checks for new desktop saves automatically. Disconnecting keeps the articles and the original ZIPs.")
                .setPositiveButton("Check now", (d,w) -> scan(activity, true))
                .setNeutralButton("Disconnect", (d,w) -> {
                    prefs(activity).edit().clear().apply();
                    activity.getSystemService(JobScheduler.class).cancel(ID);
                    try { activity.getContentResolver().releasePersistableUriPermission(Uri.parse(folder), Intent.FLAG_GRANT_READ_URI_PERMISSION); }
                    catch (SecurityException ignored) { }
                });
        }
        dialog.show();
    }

    static boolean result(Activity activity, int request, int result, Intent data) {
        if (request != REQUEST) return false;
        if (result != Activity.RESULT_OK || data == null || data.getData() == null) return true;
        Uri tree = data.getData();
        SyncState sync = SyncController.load(activity);
        if (sync != null && tree.toString().equals(sync.tree)) {
            Toast.makeText(activity, "Choose a separate folder for desktop saves.", Toast.LENGTH_LONG).show();
            return true;
        }
        try {
            activity.getContentResolver().takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            prefs(activity).edit().putString("folder", tree.toString()).apply();
        } catch (SecurityException e) {
            Toast.makeText(activity, "Couldn't keep access to that folder.", Toast.LENGTH_LONG).show();
        }
        return true;
    }

    static FolderWatch watch(MainActivity activity) {
        return new FolderWatch(activity, worker, () -> folder(activity), () -> scan(activity, false));
    }

    static void check(MainActivity activity) {
        if (folder(activity) == null) return;
        JobScheduler jobs = activity.getSystemService(JobScheduler.class);
        if (jobs.getPendingJob(ID) == null) jobs.schedule(new JobInfo.Builder(ID, new ComponentName(activity, InboxJob.class))
            .setPeriodic(3600000L).setRequiresBatteryNotLow(true).build());
        scan(activity, false);
    }

    private static void scan(MainActivity activity, boolean manual) {
        Context app = activity.getApplicationContext();
        worker.execute(() -> {
            int[] result = importFiles(app);
            activity.runOnUiThread(() -> {
                if (activity.isDestroyed() || activity.isFinishing()) return;
                if (result[0] > 0) {
                    activity.libraryChanged();
                    SyncController.sync(activity);
                }
                if (manual || result[0] > 0) Toast.makeText(activity, "Imported " + result[0] + " articles."
                    + (result[1] == 0 ? "" : " Couldn't read the inbox or a ZIP. Check folder access and downloads."), Toast.LENGTH_LONG).show();
            });
        });
    }

    private static int[] importFiles(Context context) {
        int[] result = new int[2];
        String path = folder(context);
        if (path == null) return result;
        SyncController.Tree tree = new SyncController.Tree(context, Uri.parse(path));
        SharedPreferences seen = prefs(context);
        try {
            for (SyncEngine.Entry entry : tree.list()) {
                if (Thread.currentThread().isInterrupted() || !path.equals(folder(context))) break;
                if (!entry.name.toLowerCase(Locale.ROOT).endsWith(".zip") || entry.stamp().equals(seen.getString(entry.name, null))) continue;
                try (InputStream in = tree.read(entry.name)) {
                    synchronized (DocumentFiles.changing) {
                        if (!path.equals(folder(context))) break;
                        result[0] += LibraryBackup.read(in, context.getFilesDir());
                    }
                    seen.edit().putString(entry.name, entry.stamp()).apply();
                } catch (Exception e) { result[1]++; }
            }
        } catch (Exception e) { result[1]++; }
        return result;
    }

    @Override public boolean onStartJob(JobParameters params) {
        pending = worker.submit(() -> {
            if (importFiles(this)[0] > 0) SyncController.publish(this);
            if (!Thread.currentThread().isInterrupted()) jobFinished(params, false);
        });
        return true;
    }

    @Override public boolean onStopJob(JobParameters params) {
        if (pending != null) pending.cancel(true);
        return false;
    }
}
