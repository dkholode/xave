package dev.xave.reader;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.UriPermission;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PersistableBundle;
import android.provider.DocumentsContract;
import android.text.InputType;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Keeps the library and reading progress the same on your devices, with no account or server: the devices share a folder
 * you choose, such as one in a cloud drive or one a folder sync app keeps in step, and SyncEngine keeps a sealed snapshot
 * per device in it. A code made on the first device and entered on the others is the only key.
 *
 * MainActivity opens show() from its menu, passes onActivityResult to result(), calls sync() as it comes back and as it
 * leaves, and schedule() so SyncJob syncs now and then while Xave is closed. Every sync and every change to the settings
 * runs on one thread, in order.
 */
public final class SyncController {
    static final int REQUEST = 71;
    private static final int JOB = 2;
    private static final long PERIOD_MS = 60 * 60 * 1000L;
    private static final String NEEDS_ACCESS = "Xave can't open the sync folder anymore. Choose it again under More.";
    private static final String FAILED = "Couldn't finish syncing. Xave tries again later.";
    private static final String OTHER_CODE = "A device in the sync folder uses a different code. Set it up again with Join with a code.";
    private static final ExecutorService worker = Executors.newSingleThreadExecutor();
    private static final Handler ui = new Handler(Looper.getMainLooper());
    private static final AtomicBoolean queued = new AtomicBoolean();
    // Pausing and disconnecting raise it, which stops a sync under way at its next safe point.
    private static volatile int generation;
    private static WeakReference<MainActivity> screen = new WeakReference<>(null);
    private static Setup setup;
    private static byte[] setupSecret;

    private enum Setup { START, JOIN, MOVE }

    private static final class Outcome {
        boolean configured;
        boolean changed;
        String error;
        boolean notice;
    }

    private SyncController() { }

    /** Opens sync's settings: setting it up, or how it's going and what you can change. */
    static void show(Activity activity) {
        SyncState state = load(activity);
        if (state == null) intro(activity);
        else status(activity, state);
    }

    static void sync(MainActivity activity) {
        screen = new WeakReference<>(activity);
        publish(activity);
    }

    static FolderWatch watch(Context context) {
        Context app = context.getApplicationContext();
        return new FolderWatch(app, worker, () -> {
            SyncState state = load(app);
            return state == null ? null : state.tree;
        }, () -> publish(app));
    }

    static void publish(Context context) {
        enqueue(context.getApplicationContext(), null);
    }

    /** Has SyncJob sync about hourly while sync is on, and stops it otherwise. */
    static void schedule(Context context) {
        JobScheduler jobs = context.getSystemService(JobScheduler.class);
        SyncState state = load(context);
        if (state == null || state.paused) { jobs.cancel(JOB); return; }
        // Scheduling again would restart the period, so the job already set up stays.
        if (jobs.getPendingJob(JOB) != null) return;
        jobs.schedule(new JobInfo.Builder(JOB, new ComponentName(context, SyncJob.class))
            .setPeriodic(PERIOD_MS).setRequiresBatteryNotLow(true).build());
    }

    /** Starts SyncJob's sync, returning the flag that stops it, or null when there's nothing to do. */
    static AtomicBoolean startJob(Context context, Runnable finished) {
        SyncState state = load(context);
        if (state == null || state.paused) return null;
        Context app = context.getApplicationContext();
        AtomicBoolean stop = new AtomicBoolean();
        worker.execute(() -> {
            Outcome outcome = run(app, stop::get, false);
            ui.post(() -> finish(outcome, null));
            finished.run();
        });
        return stop;
    }

    /** Handles the folder picker sync opened. Returns false for a request that isn't sync's. */
    static boolean result(Activity activity, int request, int result, Intent data) {
        if (request != REQUEST) return false;
        Setup chosen = setup;
        byte[] secret = setupSecret;
        setup = null;
        setupSecret = null;
        if (result != Activity.RESULT_OK || data == null || data.getData() == null || chosen == null) return true;
        Uri tree = data.getData();
        if (tree.toString().equals(InboxJob.folder(activity))) {
            error(activity, "Choose a separate folder for encrypted sync. This one holds desktop downloads.");
            return true;
        }
        try {
            activity.getContentResolver().takePersistableUriPermission(tree,
                Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (SecurityException e) {
            error(activity, "Xave can't keep access to that folder. Choose another one.");
            return true;
        }
        Context app = activity.getApplicationContext();
        WeakReference<Activity> owner = new WeakReference<>(activity);
        worker.execute(() -> {
            String failure = null;
            String note = null;
            String current = null;
            try {
                SyncState state = chosen == Setup.MOVE ? SyncState.load(file(app)) : new SyncState();
                if (state == null) throw new IOException("Sync was turned off");
                current = state.tree;
                SyncCrypto.Key key = new SyncCrypto.Key(chosen == Setup.MOVE ? SyncEngine.hex(state.secret) : secret);
                Tree folder = new Tree(app, tree);
                int ours = 0;
                int others = 0;
                for (SyncEngine.Entry entry : folder.list()) {
                    if (!SyncEngine.isSnapshot(entry.name) || state.device != null && entry.name.equals(SyncEngine.snapshot(state.device))) continue;
                    try (InputStream in = folder.read(entry.name)) {
                        if (SyncCrypto.matches(in, key)) ours++;
                        else others++;
                    } catch (SyncCrypto.Damaged notASnapshot) { }
                }
                if (others > 0 && ours == 0) {
                    failure = chosen == Setup.START
                        ? "Other devices already sync in this folder with their own code. To sync with them, choose Join with a code."
                        : "The devices in this folder use a different code. Check the code, or choose the folder your other device uses.";
                } else {
                    if (chosen != Setup.MOVE) {
                        state.secret = SyncEngine.hex(secret);
                        state.device = SyncEngine.hex(SyncCrypto.newSecret()).substring(0, 16);
                        state.label = label();
                    } else {
                        state.seen.clear();
                        state.peers.clear();
                        state.published = null;
                        state.own = null;
                        state.publishedProgress = null;
                        state.ownProgress = null;
                    }
                    state.tree = tree.toString();
                    state.folder = folder.name();
                    state.paused = false;
                    state.error = null;
                    state.noticed = false;
                    state.save(file(app));
                    if (current != null && !current.equals(state.tree)) release(app, Uri.parse(current));
                    if (chosen == Setup.JOIN && ours == 0)
                        note = "No other device has synced to this folder yet. Their library arrives here once one does.";
                }
            } catch (Exception e) {
                failure = "Couldn't open that folder. Choose another one.";
            }
            if (failure != null && !tree.toString().equals(current)) release(app, tree);
            String failed = failure;
            String noted = note;
            ui.post(() -> {
                if (failed == null) {
                    schedule(app);
                    enqueue(app, null);
                }
                Activity now = owner.get();
                if (now == null || now.isFinishing() || now.isDestroyed()) return;
                if (failed != null) error(now, failed);
                else if (chosen == Setup.START) showCode(now, secret, true);
                else if (noted != null) message(now, "Sync is on", noted);
                else Toast.makeText(app, chosen == Setup.MOVE ? "Sync folder changed" : "Sync is on", Toast.LENGTH_SHORT).show();
            });
        });
        return true;
    }

    private static void intro(Activity activity) {
        show(new AlertDialog.Builder(activity).setTitle("Sync your devices")
            .setMessage("Share new articles, highlights, notes and the furthest reading position. Deleting an article or replacing its text affects only this device. "
                + "Choose a folder you sync across devices. Xave encrypts its files there with your pairing code.")
            .setNegativeButton("Cancel", null)
            .setNeutralButton("Join with a code", (d, w) -> join(activity, null))
            .setPositiveButton("Set up", (d, w) -> {
                setupSecret = SyncCrypto.newSecret();
                pick(activity, Setup.START, "Choose a folder your devices share");
            }));
    }

    private static void join(Activity activity, String typed) {
        EditText code = new EditText(activity);
        code.setSingleLine(true);
        code.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        code.setTypeface(Typeface.MONOSPACE);
        code.setHint("XXXX-XXXX-XXXX-…");
        if (typed != null) code.setText(typed);
        LinearLayout box = new LinearLayout(activity);
        int pad = dp(activity, 20);
        box.setPadding(pad, 0, pad, 0);
        box.addView(code, new LinearLayout.LayoutParams(-1, -2));
        String ask = "Enter the code from Sync on your other device, or scan its QR code with your camera and paste the text.";
        show(new AlertDialog.Builder(activity).setTitle("Join with a code")
            .setMessage(typed == null ? ask : "That code isn't right. Check it on your other device and try again.")
            .setView(box)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Next", (d, w) -> {
                String text = code.getText().toString();
                byte[] secret;
                try { secret = SyncCrypto.secret(text); } catch (Exception e) { secret = null; }
                if (secret == null) { join(activity, text); return; }
                setupSecret = secret;
                pick(activity, Setup.JOIN, "Choose the folder your other device syncs to");
            }));
    }

    private static void pick(Activity activity, Setup purpose, String hint) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
            | Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        setup = purpose;
        try {
            activity.startActivityForResult(intent, REQUEST);
            Toast.makeText(activity, hint, Toast.LENGTH_LONG).show();
        } catch (ActivityNotFoundException e) {
            setup = null;
            setupSecret = null;
            error(activity, "This device has no folder picker.");
        }
    }

    private static void status(Activity activity, SyncState state) {
        long now = System.currentTimeMillis();
        List<String> lines = new ArrayList<>();
        lines.add(state.paused ? "Paused on this device." : "On, through the folder " + quote(state.folder) + ".");
        lines.add(state.synced > 0 ? "Last synced " + DateUtils.getRelativeTimeSpanString(state.synced, now, DateUtils.MINUTE_IN_MILLIS) + "." : "Not synced yet.");
        if (state.error != null) lines.add(state.error);
        if (state.peers.isEmpty()) lines.add("No other device has synced yet.");
        for (SyncState.Peer peer : state.peers.values()) {
            String name = peer.label == null || peer.label.isEmpty() ? "A device" : peer.label;
            if (SyncState.WRONG_KEY.equals(peer.problem)) lines.add(name + " uses a different code.");
            else if (SyncState.DAMAGED.equals(peer.problem)) lines.add(name + " has an incomplete or unreadable copy. Xave will retry.");
            else lines.add(name + ": updated " + DateUtils.getRelativeTimeSpanString(peer.written, now, DateUtils.MINUTE_IN_MILLIS) + ".");
        }
        Context app = activity.getApplicationContext();
        show(new AlertDialog.Builder(activity).setTitle("Sync").setMessage(String.join("\n", lines))
            .setNegativeButton("Close", null)
            .setNeutralButton("More", (d, w) -> more(activity, state))
            .setPositiveButton(state.paused ? "Resume" : "Sync now", (d, w) -> {
                if (state.paused) { pause(activity, false); return; }
                Toast.makeText(app, "Syncing…", Toast.LENGTH_SHORT).show();
                enqueue(app, outcome -> {
                    if (outcome.error != null) error(activity, outcome.error);
                    else if (outcome.configured) Toast.makeText(app, "Synced", Toast.LENGTH_SHORT).show();
                });
            }));
    }

    private static void more(Activity activity, SyncState state) {
        new AlertDialog.Builder(activity).setTitle("Sync")
            .setItems(new String[]{"Add a device", state.paused ? "Resume sync" : "Pause sync", "Choose another folder", "Disconnect this device"},
                (d, which) -> {
                    if (which == 0) showCode(activity, SyncEngine.hex(state.secret), false);
                    else if (which == 1) pause(activity, !state.paused);
                    else if (which == 2) pick(activity, Setup.MOVE, "Choose the folder to sync through");
                    else disconnect(activity);
                })
            .show();
    }

    /** Shows the code to enter on another device, as text and as a QR code to scan. */
    private static void showCode(Activity activity, byte[] secret, boolean started) {
        String code;
        try { code = SyncCrypto.code(secret); } catch (Exception e) { error(activity, "Couldn't show the code."); return; }
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        int pad = dp(activity, 20);
        box.setPadding(pad, dp(activity, 8), pad, 0);
        ImageView qr = new ImageView(activity);
        qr.setImageBitmap(qr(SyncQr.encode(code), dp(activity, 200)));
        qr.setContentDescription("QR code of the sync code");
        box.addView(qr, new LinearLayout.LayoutParams(-2, -2));
        TextView text = new TextView(activity);
        text.setText(code);
        text.setTypeface(Typeface.MONOSPACE);
        text.setTextSize(18);
        text.setTextIsSelectable(true);
        text.setGravity(Gravity.CENTER);
        text.setPadding(0, dp(activity, 12), 0, 0);
        box.addView(text, new LinearLayout.LayoutParams(-1, -2));
        show(new AlertDialog.Builder(activity).setTitle(started ? "Sync is on" : "Add a device")
            .setMessage("On your other device, open Sync, choose Join with a code, and enter this code. Then choose the same folder. "
                + "Anyone with the code and the folder can read your library.")
            .setView(box)
            .setPositiveButton("Done", null)
            .setNeutralButton("Copy code", (d, w) -> {
                ClipData clip = ClipData.newPlainText("Xave sync code", code);
                PersistableBundle extras = new PersistableBundle();
                // Android 13 and later keep a sensitive clip out of the copy preview.
                extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
                clip.getDescription().setExtras(extras);
                ((ClipboardManager)activity.getSystemService(Context.CLIPBOARD_SERVICE)).setPrimaryClip(clip);
                Toast.makeText(activity, "Code copied", Toast.LENGTH_SHORT).show();
            }));
    }

    private static Bitmap qr(boolean[][] modules, int width) {
        int border = 4;
        int count = modules.length + 2 * border;
        int scale = Math.max(1, width / count);
        int size = count * scale;
        int[] pixels = new int[size * size];
        for (int y = 0; y < size; y++) for (int x = 0; x < size; x++) {
            int my = y / scale - border;
            int mx = x / scale - border;
            boolean dark = my >= 0 && my < modules.length && mx >= 0 && mx < modules.length && modules[my][mx];
            pixels[y * size + x] = dark ? Color.BLACK : Color.WHITE;
        }
        return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888);
    }

    private static void pause(Activity activity, boolean paused) {
        Context app = activity.getApplicationContext();
        if (paused) generation++;
        worker.execute(() -> {
            try {
                SyncState state = SyncState.load(file(app));
                if (state == null) return;
                state.paused = paused;
                state.save(file(app));
            } catch (Exception e) {
                ui.post(() -> Toast.makeText(app, "Couldn't change sync. Try again.", Toast.LENGTH_SHORT).show());
                return;
            }
            ui.post(() -> {
                schedule(app);
                if (!paused) enqueue(app, null);
                Toast.makeText(app, paused ? "Sync paused" : "Sync resumed", Toast.LENGTH_SHORT).show();
            });
        });
    }

    private static void disconnect(Activity activity) {
        Context app = activity.getApplicationContext();
        show(new AlertDialog.Builder(activity).setTitle("Disconnect this device?")
            .setMessage("Your library stays on this device, and other devices keep what they have. Xave removes this device's files "
                + "from the sync folder. To sync again, you need the code from another device.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Disconnect", (d, w) -> {
                generation++;
                worker.execute(() -> {
                    boolean removed = true;
                    try {
                        SyncState state = SyncState.load(file(app));
                        if (state != null) {
                            Uri tree = Uri.parse(state.tree);
                            try {
                                Tree folder = new Tree(app, tree);
                                folder.list();
                                folder.delete(SyncEngine.snapshot(state.device));
                                folder.delete(SyncEngine.progress(state.device));
                            } catch (Exception e) { removed = false; }
                            release(app, tree);
                        }
                        Files.deleteIfExists(file(app).toPath());
                    } catch (Exception e) {
                        ui.post(() -> Toast.makeText(app, "Couldn't disconnect. Try again.", Toast.LENGTH_LONG).show());
                        return;
                    }
                    String message = removed ? "Sync is off on this device" : "Sync is off. Some encrypted files may still be in the folder.";
                    ui.post(() -> {
                        schedule(app);
                        Toast.makeText(app, message, Toast.LENGTH_LONG).show();
                    });
                });
            }));
    }

    /** Queues a sync. Syncs that start on their own share one queued run; done, for one you asked for, hears how it went. */
    private static void enqueue(Context app, Consumer<Outcome> done) {
        if (done == null && !queued.compareAndSet(false, true)) return;
        worker.execute(() -> {
            if (done == null) queued.set(false);
            Outcome outcome = run(app, () -> false, done == null);
            ui.post(() -> finish(outcome, done));
        });
    }

    private static void finish(Outcome outcome, Consumer<Outcome> done) {
        if (outcome.changed) {
            MainActivity activity = screen.get();
            if (activity != null) activity.libraryChanged();
        }
        if (done != null) done.accept(outcome);
        else if (outcome.notice) {
            Activity activity = screen.get();
            if (activity != null && !activity.isFinishing() && !activity.isDestroyed())
                Toast.makeText(activity, "Sync needs you. Open Sync from the menu to see why.", Toast.LENGTH_LONG).show();
        }
    }

    /** One sync on the worker thread. notify says whether a new problem may be announced, which marks it as shown. */
    private static Outcome run(Context app, BooleanSupplier stop, boolean notify) {
        Outcome outcome = new Outcome();
        SyncState state = load(app);
        if (state == null || state.paused) return outcome;
        outcome.configured = true;
        int started = generation;
        BooleanSupplier stopped = () -> generation != started || stop.getAsBoolean();
        SharedPreferences prefs = MainActivity.readingPreferences(app);
        Map<String, Float> positions = new HashMap<>();
        String[] names = new File(app.getFilesDir(), "library").list();
        if (names != null) for (String name : names) if (name.endsWith(".json")) positions.put(name, prefs.getFloat("position:" + name, 0));
        Map<String, Float> startingPositions = new HashMap<>(positions);
        String before = state.error;
        try {
            Uri tree = Uri.parse(state.tree);
            if (!canUse(app, tree)) throw new SecurityException("No access to the sync folder");
            SyncEngine.Result result = SyncEngine.run(app.getFilesDir(), new Tree(app, tree), state, positions,
                new File(app.getCacheDir(), "sync"), stopped, MainActivity::inUse);
            outcome.changed = result.received || result.progressed;
            state.synced = System.currentTimeMillis();
            state.error = null;
            for (SyncState.Peer peer : state.peers.values()) if (SyncState.WRONG_KEY.equals(peer.problem)) state.error = OTHER_CODE;
        } catch (CancellationException stoppedEarly) {
            outcome.changed = true;
        } catch (SecurityException e) {
            state.error = NEEDS_ACCESS;
        } catch (Exception e) {
            state.error = FAILED;
        }
        // A refreshed article can move back to the first edit. Preserve any reading done during the transfer.
        SharedPreferences.Editor edit = prefs.edit();
        for (Map.Entry<String, Float> entry : positions.entrySet()) {
            String key = "position:" + entry.getKey();
            float current = prefs.getFloat(key, 0);
            if (current == startingPositions.getOrDefault(entry.getKey(), 0f) && entry.getValue() != current)
                edit.putFloat(key, entry.getValue());
        }
        edit.apply();
        if (!Objects.equals(state.error, before)) state.noticed = false;
        outcome.error = state.error;
        // A sync that failed for now tries again on its own, so only a problem you have to fix is announced.
        if (notify && state.error != null && !state.noticed && !FAILED.equals(state.error)) {
            outcome.notice = true;
            state.noticed = true;
        }
        try { state.save(file(app)); } catch (Exception ignored) { }
        return outcome;
    }

    private static File file(Context context) {
        return new File(context.getNoBackupFilesDir(), "sync.json");
    }

    static SyncState load(Context context) {
        try { return SyncState.load(file(context)); } catch (Exception e) { return null; }
    }

    private static boolean canUse(Context context, Uri tree) {
        for (UriPermission permission : context.getContentResolver().getPersistedUriPermissions())
            if (permission.getUri().equals(tree) && permission.isReadPermission() && permission.isWritePermission()) return true;
        return false;
    }

    private static void release(Context context, Uri tree) {
        try {
            context.getContentResolver().releasePersistableUriPermission(tree,
                Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (SecurityException ignored) { }
    }

    private static String label() {
        String model = Build.MODEL == null ? "" : Build.MODEL;
        String maker = Build.MANUFACTURER == null ? "" : Build.MANUFACTURER;
        if (maker.isEmpty() || model.toLowerCase(Locale.ROOT).startsWith(maker.toLowerCase(Locale.ROOT))) return model;
        return Character.toUpperCase(maker.charAt(0)) + maker.substring(1) + " " + model;
    }

    private static String quote(String text) {
        return "“" + (text == null || text.isEmpty() ? "you chose" : text) + "”";
    }

    private static int dp(Context context, int value) {
        return (int)(value * context.getResources().getDisplayMetrics().density);
    }

    private static void error(Activity activity, String message) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        show(new AlertDialog.Builder(activity).setMessage(message).setPositiveButton("OK", null));
    }

    private static void message(Activity activity, String title, String message) {
        show(new AlertDialog.Builder(activity).setTitle(title).setMessage(message).setPositiveButton("OK", null));
    }

    /** Shows the dialog with its message lines evened out, as MainActivity's dialogs are. */
    @android.annotation.SuppressLint("WrongConstant")
    private static void show(AlertDialog.Builder dialog) {
        TextView message = dialog.show().findViewById(android.R.id.message);
        if (message != null) message.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_BALANCED);
    }

    /** The folder you chose, through the Storage Access Framework. */
    static final class Tree implements SyncEngine.Folder {
        private final ContentResolver resolver;
        private final Uri tree;
        private final Map<String, String> ids = new HashMap<>();

        Tree(Context context, Uri tree) {
            resolver = context.getContentResolver();
            this.tree = tree;
        }

        private Uri root() {
            return DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
        }

        String name() {
            try (Cursor cursor = resolver.query(root(), new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
                if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) return cursor.getString(0);
            } catch (Exception ignored) { }
            return "";
        }

        @Override public List<SyncEngine.Entry> list() throws Exception {
            Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
            String[] columns = {DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED, DocumentsContract.Document.COLUMN_SIZE};
            List<SyncEngine.Entry> entries = new ArrayList<>();
            ids.clear();
            try (Cursor cursor = resolver.query(children, columns, null, null, null)) {
                if (cursor == null) throw new IOException("The sync folder can't be listed");
                while (cursor.moveToNext()) {
                    String name = cursor.getString(1);
                    if (name == null) continue;
                    ids.put(name, cursor.getString(0));
                    entries.add(new SyncEngine.Entry(name, cursor.isNull(2) ? 0 : cursor.getLong(2), cursor.isNull(3) ? -1 : cursor.getLong(3)));
                }
            }
            return entries;
        }

        private Uri document(String name) throws IOException {
            String id = ids.get(name);
            if (id == null) throw new IOException("No such file in the sync folder");
            return DocumentsContract.buildDocumentUriUsingTree(tree, id);
        }

        @Override public InputStream read(String name) throws Exception {
            InputStream in = resolver.openInputStream(document(name));
            if (in == null) throw new IOException("The sync folder returned no input stream");
            return in;
        }

        @Override public OutputStream write(String name) throws Exception {
            Uri uri = ids.containsKey(name) ? document(name)
                : DocumentsContract.createDocument(resolver, root(), "application/octet-stream", name);
            if (uri == null) throw new IOException("Couldn't create a file in the sync folder");
            OutputStream out = resolver.openOutputStream(uri, "wt");
            if (out == null) throw new IOException("The sync folder returned no output stream");
            return out;
        }

        @Override public void delete(String name) throws Exception {
            if (ids.containsKey(name) && !DocumentsContract.deleteDocument(resolver, document(name)))
                throw new IOException("Could not delete sync file");
        }
    }
}
