package dev.xave.reader;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.ConnectivityManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.print.PrintManager;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.IntConsumer;

public class MainActivity extends Activity {
    private LinearLayout screen;
    private WebView browser;
    // The pages captures are drawing figures on. Each outlives its capture screen, since a capture tapped there still saves.
    private final Set<WebView> capturing = new HashSet<>();
    private TextView status;
    private TextView tip;
    private static final String REVIEW_TIP = "Scroll to load more first. Replies aren't saved.";
    // How long a new save waits for its images before the reader opens on the text alone. Most finish sooner, and opening
    // once with them spares an e-ink screen a second full redraw.
    private static final long READER_WAIT_MS = 1500;
    // Set while a link may still save without a tap; null once it saves, stops, or you take over.
    private AutoSave autoSave;
    // The saved item this capture replaces, when you went back to its own post to capture it again.
    private File replacing;
    private String collector;
    private String mode = "library";
    private JSONObject document;
    private Map<String, ReaderDocument.Picture> documentPictures;
    // Whether the reader has scrolled to the saved reading position. Until then its scroll is not the reading position.
    private boolean positioned;
    private int restoredScroll = -1;
    private static final String DOCUMENT = "https://offline.xave.invalid/?";
    // Counts reader loads, so a reload's position isn't restored by the previous load's late callback.
    private int documentLoads;
    private int documentShown;
    private boolean reloadOnceShown;
    private File currentFile;
    private WebView sourceBrowser;
    private String sourceUrl;
    private TextView readingProgress;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    // Image downloads run apart from io so they never delay opening, saving, or exporting articles.
    // Static and never shut down, so a capture finishing after its screen closed still saves.
    private static final ExecutorService captures = CapturePage.saves;
    // Reads and changes of the "Xave later" queue, in order and never behind an image download, so a link you discarded
    // is gone before the next look at the queue.
    private static final ExecutorService queueing = Executors.newSingleThreadExecutor();
    // Backups, restores and exports can take minutes, so they run apart from io, which opens and deletes items. Static so
    // one that outlives its screen finishes.
    private static final ExecutorService files = Executors.newSingleThreadExecutor();
    private static final LibraryIndex index = new LibraryIndex();
    // Title searches run apart from io, where a restore can hold them up and they would hold up the item you open.
    private static final ExecutorService titles = Executors.newSingleThreadExecutor();
    // Held while deleting, restoring, or rewriting an article, so a deleted save never comes back and a retry never
    // publishes into the middle of a restore.
    private static final Object deleting = DocumentFiles.changing;
    private boolean pageFailed;
    private boolean foreground;
    private boolean pollHeld;
    private boolean anyPageFinished;
    // Orphaned images come only from a process that died mid-capture, so one check per process is enough.
    private static boolean orphansChecked;
    private volatile int generation;
    private boolean busy;
    private int zoom;
    private String pendingExportFile;
    private ArrayList<String> pendingEpub;
    private TextView exportPill;
    private boolean dark;
    // Set when dark mode switched during a capture; the new theme waits until you leave the loaded page.
    private boolean themeStale;
    private Dialog imageViewer;
    private LinearLayout libraryEntries;
    private ListView libraryScroll;
    private LibraryRows libraryRows;
    // Background saves can insert articles above the row we want to return to.
    private String libraryAnchor;
    private int libraryTop;
    // Bumped for each search, so a slower one drops its results once you type more.
    private volatile int searchRun;
    // Deleted items Undo can bring back, while the library you deleted them from shows.
    private List<File> trashed;
    private Runnable undoTimer;
    // Selecting happens in the library's own list, so it keeps your place; these bars swap while it does.
    private boolean selecting, offerHidden;
    private View libraryBar, linkField, selectBar;
    private TextView deletePill;
    // An item opened from a match in its text, which opens showing the matches.
    private String pendingFind;
    // Opened at a search match, so where Find left the page isn't where you read up to until you scroll it yourself.
    private boolean foundOpen;
    // Where the page was when you first touched it or pressed a key after it opened at a match, or -1. Only a scroll away
    // from there is yours, since a tap or a key such as Back can't move the page. Previous and Next reset it, since their
    // jump isn't yours either.
    private int foundFrom = -1;
    private LinearLayout copiedOffer;
    private String filter = "";
    private EditText search;
    // Set while the reader shows search matches.
    private String finding;
    private TextView findPrev, findNext;
    private final ArrayList<Bundle> trail = new ArrayList<>();
    private PaperReader paper;
    private boolean openPaper;
    private int paperOffset = -1;
    // Set just after a highlight is saved. The WebView keeps the selection, and shows its menu again once Xave has focus
    // back; closing that menu is what clears the selection.
    private boolean unselect;
    private final Runnable keepSelections = () -> unselect = false;
    private LinearLayout highlightBar;
    private final Runnable hideHighlighted = this::hideHighlighted;
    // A highlight opened from Notes, which the reader goes to instead of where you left off.
    private JSONObject pendingHighlight;
    private boolean fromNotes;
    private NoteRows noteRows;
    // The highlights file of the article page open in Notes, kept while reading from it so Back can return there.
    private String noteGroup;
    // The article whose reader opened the page in Notes, which Back from the page returns to.
    private File notesReturn;
    // Matches to step past after a search lands, so a highlight opens at its own copy of words the text repeats.
    private int findSteps;
    // The open article's highlights as [start, end) in its text, and its highlighted figures' images, shown marked.
    private List<int[]> documentMarks = Collections.emptyList();
    private Set<String> documentFigures = Collections.emptySet();
    // Saves still downloading, by post key. Static so a link opened again from a new screen or activity waits for its save.
    private static final Set<String> saving = Collections.newSetFromMap(new ConcurrentHashMap<>());
    // Saved items whose missing images are downloading, by file name, so a second tap doesn't start a second download.
    private static final Set<String> retrying = Collections.newSetFromMap(new ConcurrentHashMap<>());
    // Saves whose text is stored while their images still download, by file name, so the reader shows those images as on
    // their way rather than missing.
    private static final Set<String> savingImages = Collections.newSetFromMap(new ConcurrentHashMap<>());
    // Whether the reader shows a save whose images are still downloading.
    private boolean documentSaving;
    // The reader bar's note, and the hint it ends with: the save confirmation and image progress.
    private TextView readerNote;
    private String readerHint = "";
    // The activity on screen, so a save that outlives the one that started it updates the library you see.
    private static volatile WeakReference<MainActivity> onScreen = new WeakReference<>(null);

    // The post whose saved copy this screen already looked up.
    private String checkedKey;
    // Set until that lookup finishes, so an automatic capture can't save a copy it would have found.
    private boolean lookingUp;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable poll = this::pollStatus;
    private final Set<File> selected = new HashSet<>();
    // Bookmarks by link in X's order, newest first, kept as X scrolls them off its page.
    private final Map<String, JSONObject> listed = new LinkedHashMap<>();
    private final Set<String> chosen = new HashSet<>();
    private ScrollView choices;
    private TextView choose;
    // Oldest bookmark first, so the newest-first library ends up in X's order. A saved post's linked pages follow it,
    // marked "linked".
    private List<JSONObject> importing;
    // Saves outlive a stopped import, so each import's number keeps their results out of the next one's counts.
    private int importAt, imported, importedLinked, importWriting, importRun;
    // Post keys in the library when you chose, plus each one this import saves, so a linked article saves once.
    private Set<String> importKnown = new HashSet<>();
    // Posts known to be in the library during a run of shared links: stored when it started, or stored by it.
    private Set<String> importStored = new HashSet<>();
    // The page shown when the current item started loading, whose late errors aren't the item's.
    private String importLeft;
    // The load whose page has started off t.co. A linked page can share its URL with the one before it, so only this tells
    // that it has opened.
    private int importStarted;
    // Set while saving the links of a post you shared or pasted, rather than bookmarks: the post, its stored file, and the
    // first linked post that saved, which opens in the post's place when the links are done.
    private JSONObject following;
    private File importPost, importArticle;
    private boolean importLanding;
    private boolean importEnding;
    private final List<JSONObject> importFailed = new ArrayList<>();
    private AutoSave importStep;
    // Counts bookmark loads, so a late callback from the previous bookmark's page can't act on the next one.
    private int importLoads;
    // The HTTP status of the page the current item loaded, when it reported an error.
    private int importHttpStatus;
    // Set while the import saves links shared with "Xave later", and when you chose to drop the ones it hasn't reached.
    private boolean importShared, importDiscard;
    // Links this run already took out of the queue. Taking one out again would drop the same link shared since.
    private final Set<String> importForgotten = new HashSet<>();
    // The article each linked page this import loaded led to, so another post that links there reuses it without loading it.
    private final Map<String, String> importResolved = new HashMap<>();
    // Set when Xave opens or comes back to the front, so links shared with "Xave later" start saving once the library
    // shows, rather than pulling you out of what you were reading.
    private boolean checkShared;
    // Where the reader was scrolled when its images arrived, for the reload to return to, or -1.
    private int readerRestoreY = -1;
    // How far down the page the last touch on the reader came down, from 0 to 1, or -1 before one. A selection arrives
    // as text alone, so this tells which copy of a repeated phrase you pressed on.
    private float touchedAt = -1;
    private int returnY = -1;

    // Activity.getPreferences uses the local class name, which includes the package on suffixed builds.
    static SharedPreferences readingPreferences(Context context) {
        String name = new android.content.ComponentName(context, MainActivity.class).getShortClassName();
        return context.getSharedPreferences(name.startsWith(".") ? name.substring(1) : name, MODE_PRIVATE);
    }

    @Override public void onCreate(Bundle state) {
        String theme = getPreferences(0).getString("theme", "system");
        dark = "dark".equals(theme) || "system".equals(theme)
            && (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        if (dark) setTheme(R.style.AppTheme_Dark);
        super.onCreate(state);
        CaptureJob.foreground(true);
        UpdateJob.schedule(this);
        UpdateJob.catchUp(this);
        onScreen = new WeakReference<>(this);
        zoom = getPreferences(0).getInt("zoom", systemZoom());
        try (InputStream in = getAssets().open("capture.js")) {
            collector = new String(ImageDownloads.readLimited(in, 200000, Long.MAX_VALUE), StandardCharsets.UTF_8);
        } catch (Exception e) { error("Xave couldn't load a required file. Close Xave and open it again."); return; }
        boolean sameProcess = orphansChecked;
        if (!orphansChecked) {
            orphansChecked = true;
            // Queued ahead of this screen's captures, and later screens never sweep, so no capture in flight is touched.
            SharedPreferences positions = getPreferences(0);
            captures.execute(() -> {
                try {
                    // What you deleted while Xave last ran can't be undone anymore.
                    SharedPreferences.Editor edit = positions.edit();
                    // Undo can move an article back while the sweep runs, so the sweep waits for it.
                    synchronized (deleting) {
                        for (String name : DocumentFiles.emptyTrash(getFilesDir())) {
                            edit.remove("position:" + name).remove("updated:" + name);
                        }
                        DocumentFiles.removeOrphanImages(getFilesDir());
                        stills().removeOrphans(getFilesDir());
                    }
                    edit.apply();
                } catch (Exception ignored) { }
            });
        }
        if (state != null) {
            filter = state.getString("libraryFilter", "");
            if (state.getString("savedItem") == null) restoreAnchor(state);
            // A theme change rebuilds the library you deleted from, which keeps its Undo. A new process has emptied the trash.
            ArrayList<String> undo = state.getStringArrayList("trashed");
            if (sameProcess && undo != null) {
                trashed = new ArrayList<>();
                for (String path : undo) if (new File(path).isFile()) trashed.add(new File(path));
            }
        }
        showLibrary();
        // Also when Android restarts Xave from saved state, which is how you often come back after sharing to "Xave later".
        checkShared = true;
        // Opened again from Recents, Android repeats the intent that first opened Xave, such as a share already saved.
        if (state == null) { if ((getIntent().getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0) handleIntent(getIntent()); }
        else {
            pendingExportFile = state.getString("pendingExportFile");
            pendingEpub = state.getStringArrayList("pendingEpub");
            String savedItem = state.getString("savedItem");
            if (savedItem != null && savedItem.equals(new File(savedItem).getName())
                    && new File(library(), savedItem).isFile()) {
                restoreTrail(state);
                openPaper = state.getBoolean("paper");
                noteGroup = state.getString("noteGroup");
                fromNotes = state.getBoolean("fromNotes") && noteGroup != null;
                openSaved(new File(library(), savedItem));
                restoreAnchor(state);
            }
            else if (state.getString("onlineUrl") != null) {
                // Only the link survives Android restarting Xave, so posts loaded by scrolling must load again.
                openOnline(state.getString("onlineUrl"), true);
                if ("online".equals(mode)) tip.setText("Xave restarted. Scroll to load posts again, then tap Capture.");
            }
            else if (state.getBoolean("notes")) {
                String back = state.getString("notesReturn"), group = state.getString("noteGroup");
                if (back != null && back.equals(new File(back).getName()) && new File(library(), back).isFile()) notesReturn = new File(library(), back);
                if (group == null) showNotes(); else showNoteGroup(group);
            }
        }
    }

    private void restoreTrail(Bundle state) {
        ArrayList<Bundle> history = state.getParcelableArrayList("trail");
        if (history != null) for (Bundle visit : history) {
            String name = visit.getString("file", "");
            File file = new File(library(), name);
            if (name.equals(file.getName()) && file.isFile()) trail.add(visit);
        }
    }

    @Override public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        if (!"system".equals(getPreferences(0).getString("theme", "system"))) return;
        boolean night = (config.uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        if (night == dark) return;
        // Recreating would reload the loaded page and drop its scrolled-in posts, so a capture keeps its theme.
        if (onX(mode)) themeStale = true; else recreate();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        rememberPosition();
        if ("reader".equals(mode) && currentFile != null) {
            state.putString("savedItem", currentFile.getName());
            state.putBoolean("paper", paper != null);
            state.putBoolean("fromNotes", fromNotes);
            state.putParcelableArrayList("trail", new ArrayList<>(trail));
        }
        if ("online".equals(mode) && browser != null) state.putString("onlineUrl", browser.getUrl());
        state.putBoolean("notes", "notes".equals(mode));
        state.putString("noteGroup", noteGroup);
        if ("notes".equals(mode) && notesReturn != null) state.putString("notesReturn", notesReturn.getName());
        state.putString("pendingExportFile", pendingExportFile);
        state.putStringArrayList("pendingEpub", pendingEpub);
        state.putString("libraryFilter", filter);
        if ("library".equals(mode) && trashed != null) {
            ArrayList<String> undo = new ArrayList<>();
            for (File file : trashed) undo.add(file.getPath());
            state.putStringArrayList("trashed", undo);
        }
        if ("library".equals(mode)) rememberLibraryScroll();
        state.putString("libraryAnchor", libraryAnchor);
        state.putInt("libraryTop", libraryTop);
        super.onSaveInstanceState(state);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    private void handleIntent(Intent intent) {
        if (HighlightText.ACTION.equals(intent.getAction())) {
            String selected = HighlightText.selected;
            HighlightText.selected = null;
            if (selected != null) highlight(selected);
            return;
        }
        if (Intent.ACTION_PROCESS_TEXT.equals(intent.getAction())) {
            CharSequence selected = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT);
            if (selected != null && selected.toString().trim().length() > 0)
                importLocal(() -> LocalImport.selection(this, selected.toString().trim()), TEXT_FAILED);
            return;
        }
        if (Intent.ACTION_SEND.equals(intent.getAction()) && "application/pdf".equals(intent.getType())) {
            Uri pdf = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (pdf != null && "content".equals(pdf.getScheme())) importPdf(pdf);
            return;
        }
        if (!Intent.ACTION_SEND.equals(intent.getAction())) return;
        // A link you shared to open now goes first; the queue waits for the next time you open Xave.
        checkShared = false;
        CharSequence shared = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
        String text = shared == null ? null : shared.toString();
        if (text == null) return;
        String link = ReaderDocument.sharedLink(text);
        if (link != null) open(link);
        else if (!text.trim().isEmpty()) importLocal(() -> LocalImport.selection(this, text.trim()), TEXT_FAILED);
    }

    private static final String PDF_FAILED = "Couldn't save this PDF. It must be unlocked, under 64 MB and at most 250 pages.";
    private static final String TEXT_FAILED = "Couldn't save this text. Check available storage.";

    private void importLocal(java.util.concurrent.Callable<File> action, String failure) {
        int token = generation;
        checkShared = false;
        Toast.makeText(this, "Saving offline…", Toast.LENGTH_SHORT).show();
        captures.execute(() -> {
            try {
                File item = action.call();
                runOnUiThread(() -> {
                    if (token == generation && !isFinishing()) openSaved(item);
                    else if ("library".equals(mode) && !isDestroyed()) fillLibrary();
                });
            } catch (Exception e) {
                runOnUiThread(() -> error(failure));
            }
        });
    }

    private void importPdf(Uri uri) {
        importLocal(() -> {
            String title = "Saved PDF";
            try (android.database.Cursor cursor = getContentResolver().query(uri,
                    new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                if (cursor != null && cursor.moveToFirst()) title = cursor.getString(0);
            }
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                return LocalImport.pdf(this, in, title, "");
            }
        }, PDF_FAILED);
    }

    private int dp(int value) { return (int)(value * getResources().getDisplayMetrics().density); }
    private int fg() { return dark ? 0xFFEEEEEE : Color.BLACK; }
    private int bg() { return dark ? Color.BLACK : Color.WHITE; }
    private int muted() { return dark ? 0xFFAAAAAA : 0xFF555555; }

    private void layout(String nextMode) {
        if (paper != null) { paper.dismiss(); paper = null; }
        else rememberPosition();
        restoredScroll = -1;
        generation++;
        searchRun++;
        busy = false;
        ui.removeCallbacks(poll);
        ui.removeCallbacks(undoTimer);
        selecting = false;
        if (imageViewer != null) imageViewer.dismiss();
        if (browser != null) {
            browser.stopLoading();
            if (browser.getParent() != null) ((android.view.ViewGroup)browser.getParent()).removeView(browser);
            if (!capturing.contains(browser)) browser.destroy();
            browser = null;
        }
        if (!"library".equals(nextMode)) endUndo();
        if (!"reader".equals(nextMode)) { trail.clear(); fromNotes = false; pendingHighlight = null; }
        noteRows = null;
        mode = nextMode;
        screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        screen.setPadding(dp(10), dp(8), dp(10), 0);
        // Android 15 draws apps edge to edge, so keep content clear of system bars and the keyboard.
        screen.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(dp(10) + insets.getSystemWindowInsetLeft(), dp(8) + insets.getSystemWindowInsetTop(),
                dp(10) + insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });
        screen.setBackgroundColor(bg());
        setContentView(screen);
        getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (themeStale && !onX(nextMode)) { themeStale = false; recreate(); }
    }

    /**
     * The screens a theme change waits to leave, because recreating would drop what they hold: a loaded X page while you
     * capture a link, list your bookmarks, or import them, and the list of bookmarks that didn't import.
     */
    private static boolean onX(String mode) {
        return "online".equals(mode) || "bookmarks".equals(mode) || "import".equals(mode) || "imported".equals(mode);
    }

    // Lint wants LineBreaker's constant, which needs API 29; Layout's has the same value back to API 23.
    @android.annotation.SuppressLint("WrongConstant")
    private TextView label(String text, int size) {
        TextView view = new TextView(this);
        view.setText(text); view.setTextSize(size); view.setTextColor(fg());
        // Evens out wrapped lines; the default fills each line and can leave one word alone on the last.
        view.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_BALANCED);
        view.setPadding(dp(4), dp(7), dp(4), dp(7));
        return view;
    }

    /** Two lines at most, cut off with "…". Balanced only once the text is known to fit, since balancing cut-off text shortens its first line. */
    @android.annotation.SuppressLint("WrongConstant")
    private static void clamp(TextView view) {
        view.setMaxLines(2); view.setEllipsize(TextUtils.TruncateAt.END);
        view.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_HIGH_QUALITY);
        view.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
                view.removeOnLayoutChangeListener(this);
                android.text.Layout shown = view.getLayout();
                if (shown != null && shown.getEllipsisCount(shown.getLineCount() - 1) == 0)
                    view.post(() -> view.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_BALANCED));
            }
        });
    }

    private GradientDrawable outline(boolean filled) {
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(dp(24)); shape.setStroke(dp(2), fg());
        if (filled) shape.setColor(fg());
        return shape;
    }

    // Outlined and filled pills instead of grey Material buttons, which dither on e-ink screens.
    private TextView pill(String text, boolean filled, Runnable action) {
        TextView b = new TextView(this);
        b.setText(text); b.setTextSize(16); b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(filled ? bg() : fg()); b.setBackground(outline(filled));
        b.setGravity(Gravity.CENTER); b.setMinHeight(dp(48)); b.setPadding(dp(20), 0, dp(20), 0);
        b.setOnClickListener(v -> action.run());
        announceAsButton(b);
        return b;
    }

    private TextView icon(String glyph, String description, View.OnClickListener action) {
        TextView b = label(glyph, 30);
        b.setGravity(Gravity.CENTER); b.setMinWidth(dp(48)); b.setMinHeight(dp(48));
        b.setContentDescription(description);
        b.setOnClickListener(action);
        announceAsButton(b);
        return b;
    }

    /** Pills and icons are styled TextViews, so TalkBack would not otherwise say they are buttons. */
    private static void announceAsButton(View view) {
        view.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(Button.class.getName());
            }
        });
    }

    private LinearLayout bar() {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        screen.addView(row);
        return row;
    }

    private void divider(LinearLayout parent) {
        View line = new View(this);
        line.setBackgroundColor(fg() & 0x40FFFFFF);
        parent.addView(line, new LinearLayout.LayoutParams(-1, dp(1)));
    }

    private void section(LinearLayout entries, String text) {
        TextView view = label(text.toUpperCase(java.util.Locale.ROOT), 13);
        view.setTypeface(Typeface.DEFAULT_BOLD); view.setTextColor(muted()); view.setLetterSpacing(0.06f);
        view.setPadding(0, dp(18), 0, dp(4));
        entries.addView(view);
    }

    private void popup(View anchor, String[] items, IntConsumer choose) {
        PopupMenu menu = new PopupMenu(this, anchor);
        for (int i = 0; i < items.length; i++) menu.getMenu().add(0, i, i, items[i]);
        menu.setOnMenuItemClickListener(item -> { choose.accept(item.getItemId()); return true; });
        menu.show();
    }

    private static File[] newestFirst(File dir) {
        File[] files = dir.listFiles((d,name) -> name.endsWith(".json"));
        if (files == null) return new File[0];
        Map<File, Long> dates = new HashMap<>();
        for (File file : files) dates.put(file, file.lastModified());
        Arrays.sort(files, (a,b) -> Long.compare(dates.get(b), dates.get(a)));
        return files;
    }

    /** Undo is over, so the items leave the trash now and a backup can bring them back before the next start. */
    private void endUndo() {
        if (trashed == null) return;
        List<File> gone = trashed;
        trashed = null;
        SharedPreferences positions = getPreferences(0);
        io.execute(() -> {
            SharedPreferences.Editor edit = positions.edit();
            synchronized (deleting) {
                for (File file : gone) {
                    try {
                        DocumentFiles.delete(file);
                        edit.remove("position:" + file.getName()).remove("updated:" + file.getName());
                    } catch (Exception ignored) { }
                }
                stills().removeOrphans(getFilesDir());
            }
            edit.apply();
        });
    }

    private void showLibrary() {
        destroySource();
        layout("library"); document = null; currentFile = null;
        LinearLayout top = bar();
        TextView name = label("Xave", 28); name.setTypeface(Typeface.DEFAULT_BOLD); name.setPadding(0, 0, 0, 0);
        top.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
        search = new EditText(this);
        top.addView(icon("⋮", "More options", v -> popup(v, new String[]{"Notes", "Search", "Select", "Following",
                "Import", "Library files", "Settings"}, which -> {
            if (which == 0) showNotes();
            else if (which == 1) { search.setVisibility(View.VISIBLE); search.requestFocus(); readTitles(); }
            else if (which == 2) startSelection(null);
            else if (which == 3) UpdateJob.manage(this);
            else if (which == 4) popup(v, new String[]{"Import X bookmarks", "Import PDF"}, item -> {
                if (item == 0) showBookmarks();
                else try { startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("application/pdf"), 72); }
                catch (android.content.ActivityNotFoundException e) { error("This device has no file picker."); }
            });
            else if (which == 5) popup(v, new String[]{"Send library", "Back up library", "Restore from backup"}, item -> {
                if (item == 0) sendLibrary();
                else if (item == 1) backUp();
                else restore();
            });
            else settings();
        })));
        libraryBar = top;
        LinearLayout choose = bar();
        choose.setVisibility(View.GONE);
        choose.addView(icon("‹", "Stop selecting", v -> endSelection()));
        TextView heading = label("Select items", 19);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        choose.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        exportPill = pill("Export", false, this::exportSelection);
        exportPill.setContentDescription("Export as EPUB");
        choose.addView(exportPill);
        deletePill = pill("Delete", true, this::applySelection);
        choose.addView(deletePill);
        selectBar = choose;
        LinearLayout field = bar();
        linkField = field;
        field.setBackground(outline(false)); field.setPadding(dp(16), dp(3), dp(3), dp(3));
        ((LinearLayout.LayoutParams)field.getLayoutParams()).setMargins(0, dp(10), 0, dp(4));
        EditText url = new EditText(this);
        url.setTextSize(17); url.setSingleLine(true); url.setHint("Paste a link to save it");
        url.setTextColor(fg()); url.setHintTextColor(muted()); url.setBackground(null);
        url.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        url.setImeOptions(EditorInfo.IME_ACTION_GO);
        url.setOnEditorActionListener((v, action, event) -> {
            if (event == null || event.getAction() == KeyEvent.ACTION_DOWN) open(url.getText().toString());
            return true;
        });
        field.addView(url, new LinearLayout.LayoutParams(0, -2, 1));
        field.addView(pill("Open", true, () -> open(url.getText().toString())));
        copiedOffer = bar();
        copiedOffer.setVisibility(View.GONE);
        search.setTextSize(17); search.setSingleLine(true); search.setHint("Search library");
        search.setTextColor(fg()); search.setHintTextColor(muted()); search.setVisibility(View.GONE);
        // A search you came back to from an item stays, so Back returns to its results.
        if (!filter.isEmpty()) { search.setText(filter); search.setVisibility(View.VISIBLE); }
        search.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) { }
            @Override public void afterTextChanged(android.text.Editable text) { filter = text.toString().trim(); searchTitles(); }
        });
        screen.addView(search);
        libraryEntries = new LinearLayout(this);
        libraryEntries.setOrientation(LinearLayout.VERTICAL);
        libraryScroll = articleList(libraryEntries);
        libraryRows = null;
        if (trashed != null && !trashed.isEmpty()) {
            LinearLayout undo = bar();
            undo.setPadding(0, dp(6), 0, dp(6));
            undo.addView(label("Deleted " + trashed.size() + (trashed.size() == 1 ? " item" : " items"), 16), new LinearLayout.LayoutParams(0, -2, 1));
            undo.addView(pill("Undo", true, () -> undoDelete(undo)));
            List<File> batch = trashed;
            undoTimer = () -> {
                if (trashed != batch) return;
                screen.removeView(undo);
                endUndo();
                if (checkShared) { checkShared = false; saveShared(); }
            };
            ui.postDelayed(undoTimer, 5000);
        }
        fillLibrary();
        if (checkShared) { checkShared = false; saveShared(); }
        // Focus that came back while the reader showed didn't look at the clipboard.
        if (hasWindowFocus() && !busy) offerCopiedLink();
    }

    /** Rebuilds only the list, so a save finishing in the background shows up without clearing a link you are typing. */
    private void fillLibrary() {
        List<File> shown = new ArrayList<>(), rest = new ArrayList<>();
        int run = ++searchRun;
        fillLibrary(run, matchTitles(run, filter, getPreferences(0).getBoolean("unreadOnly", false), shown, rest), shown, rest);
    }

    /** Fills the list for a letter you typed, off the screen's thread, so typing never waits for a big library. */
    private void searchTitles() {
        if (filter.isEmpty()) { fillLibrary(); return; }
        int run = ++searchRun;
        String query = filter;
        boolean unread = getPreferences(0).getBoolean("unreadOnly", false);
        titles.execute(() -> {
            if (run != searchRun) return;
            List<File> shown = new ArrayList<>(), rest = new ArrayList<>();
            File[] files = matchTitles(run, query, unread, shown, rest);
            runOnUiThread(() -> { if (run == searchRun && "library".equals(mode)) fillLibrary(run, files, shown, rest); });
        });
    }

    /** Has the index read every row while you reach for the first letter, which then only checks them. */
    private void readTitles() {
        int run = searchRun;
        titles.execute(() -> {
            if (run != searchRun) return;
            for (File file : newestFirst(library())) {
                if (run != searchRun) return;
                index.titled(file, "");
            }
        });
    }

    /** Sorts the library into shown, whose titles match query, and rest, and returns all of it. Stops early once run is over. */
    private File[] matchTitles(int run, String query, boolean unread, List<File> shown, List<File> rest) {
        File[] files = newestFirst(library());
        for (File file : files) {
            if (run != searchRun) break;
            if (unread && "Read".equals(readState(file))) continue;
            if (query.isEmpty() || index.titled(file, query)) shown.add(file); else rest.add(file);
        }
        return files;
    }

    private void fillLibrary(int run, File[] files, List<File> shown, List<File> rest) {
        boolean unread = getPreferences(0).getBoolean("unreadOnly", false);
        if (libraryRows != null) {
            if (!filter.equals(libraryRows.query) || unread != libraryRows.unread) libraryAnchor = null;
            else if (libraryAnchor == null) rememberLibraryScroll();
        }
        libraryEntries.removeAllViews();
        String query = filter;
        TextView title = heading(!query.isEmpty() ? "Matches · " + shown.size() + " of " + files.length
            : unread ? "Unread · " + shown.size() + " of " + files.length : "Saved · " + files.length, files.length > 0, unread);
        TextView empty = null;
        if (shown.isEmpty()) {
            empty = label(files.length == 0 ? "Share a post to Xave, or paste its link above.\n\n"
                    + (getPreferences(0).getBoolean("review", false) ? "Review each page, then tap Capture."
                        : "Posts, threads, and articles save once they load.")
                : !query.isEmpty() ? (rest.isEmpty() ? "Nothing saved matches \"" + query + "\"." : "Searching saved text…")
                : "Everything here is read.", 17);
            empty.setTextColor(muted()); empty.setPadding(0, dp(8), 0, dp(8));
            libraryEntries.addView(empty);
        }
        libraryRows = new LibraryRows(shown, query, unread, selecting ? deletePill : null);
        libraryScroll.setAdapter(libraryRows);
        if (!query.isEmpty() && !rest.isEmpty()) searchText(run, query, rest, empty,
            more -> title.setText(("Matches · " + (shown.size() + more) + " of " + files.length).toUpperCase(java.util.Locale.ROOT)));
        else restoreLibraryScroll();
    }

    /** A section heading, with a switch between every item and those you haven't finished. Returns its text, to recount. */
    private TextView heading(String text, boolean toggle, boolean unread) {
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.BOTTOM);
        section(head, text);
        head.getChildAt(0).setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        if (toggle) {
            TextView flip = label(unread ? "Show all" : "Show unread", 14);
            flip.setTextColor(muted()); flip.setPadding(dp(12), dp(18), dp(4), dp(4));
            flip.setOnClickListener(v -> { getPreferences(0).edit().putBoolean("unreadOnly", !unread).apply(); fillLibrary(); });
            announceAsButton(flip);
            head.addView(flip);
        }
        libraryEntries.addView(head);
        return (TextView) head.getChildAt(0);
    }

    /** Searches the saved text of the items whose titles didn't match, once typing pauses, off the screen's thread.
     * recount takes how many more items matched, for the heading. */
    private void searchText(int run, String query, List<File> files, TextView empty, IntConsumer recount) {
        ui.postDelayed(() -> {
            if (run != searchRun) return;
            io.execute(() -> {
                List<File> found = new ArrayList<>();
                List<String> matches = new ArrayList<>();
                for (File file : files) {
                    if (run != searchRun) return;
                    try {
                        String match = index.find(file, query);
                        if (match != null) { found.add(file); matches.add(match); }
                    } catch (Exception ignored) { }
                }
                runOnUiThread(() -> {
                    if (run != searchRun || !"library".equals(mode)) return;
                    if (empty != null && found.isEmpty()) empty.setText("Nothing saved matches \"" + query + "\".");
                    else if (empty != null) libraryEntries.removeView(empty);
                    if (!found.isEmpty()) {
                        recount.accept(found.size());
                        libraryRows.matches.addAll(matches);
                        libraryRows.files.addAll(found);
                        libraryRows.notifyDataSetChanged();
                    }
                    restoreLibraryScroll();
                });
            });
        }, 300);
    }

    private void restoreAnchor(Bundle state) {
        libraryAnchor = state.getString("libraryAnchor");
        libraryTop = state.getInt("libraryTop");
    }

    private void rememberLibraryScroll() {
        if (libraryRows == null || libraryScroll.getChildCount() == 0) return;
        int first = libraryScroll.getFirstVisiblePosition() - 1;
        libraryAnchor = first < 0 || first >= libraryRows.files.size() ? null : libraryRows.files.get(first).getName();
        libraryTop = libraryScroll.getChildAt(0).getTop();
    }

    private void restoreLibraryScroll() {
        if (libraryAnchor == null) return;
        int position = libraryRows.files.indexOf(new File(library(), libraryAnchor));
        if (position >= 0) libraryScroll.setSelectionFromTop(position + 1, libraryTop);
        libraryAnchor = null;
    }

    private String readState(File file) {
        String key = "position:" + file.getName();
        SharedPreferences prefs = getPreferences(0);
        return ReaderDocument.readState(prefs.contains(key) ? prefs.getFloat(key, 0) : null,
            prefs.getBoolean("updated:" + file.getName(), false));
    }

    private ListView articleList(LinearLayout header) {
        ListView list = new ListView(this);
        list.setDivider(null);
        list.addHeaderView(header, null, false);
        screen.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        return list;
    }

    private final class LibraryRows extends BaseAdapter {
        final List<File> files;
        final String query;
        final boolean unread;
        final TextView action;
        final List<String> matches = new ArrayList<>();

        LibraryRows(List<File> files, String query, boolean unread, TextView action) {
            this.files = files;
            this.query = query;
            this.unread = unread;
            this.action = action;
        }

        @Override public int getCount() { return files.size(); }
        @Override public File getItem(int position) { return files.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override public View getView(int position, View reuse, android.view.ViewGroup parent) {
            LibraryRow row = reuse == null ? new LibraryRow(action) : (LibraryRow)reuse;
            int match = position - (files.size() - matches.size());
            row.bind(getItem(position), match < 0 ? null : matches.get(match), query, match == 0 ? matches.size() : 0);
            return row;
        }
    }

    private final class LibraryRow extends LinearLayout {
        final TextView item, detail, quote, header;
        final CheckBox box;
        File file;
        String query;

        LibraryRow(TextView action) {
            super(MainActivity.this);
            setOrientation(VERTICAL);
            section(this, "");
            header = (TextView)getChildAt(0);
            LinearLayout row = new LinearLayout(MainActivity.this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(12), 0, dp(12));
            addView(row);
            divider(this);
            if (action != null) {
                box = new CheckBox(MainActivity.this);
                box.setClickable(false);
                box.setFocusable(false);
                box.setButtonTintList(ColorStateList.valueOf(fg()));
                row.addView(box);
                row.setOnClickListener(v -> {
                    box.toggle();
                    if (box.isChecked()) selected.add(file); else selected.remove(file);
                    updateSelection(action);
                });
            } else {
                box = null;
                row.setOnClickListener(v -> openSaved(file, query == null ? null : MainActivity.this.filter));
                row.setOnLongClickListener(v -> { startSelection(file); return true; });
            }
            LinearLayout text = new LinearLayout(MainActivity.this);
            text.setOrientation(VERTICAL);
            row.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
            item = label("", 18);
            item.setPadding(0, 0, 0, 0);
            clamp(item);
            detail = label("", 14);
            detail.setPadding(0, dp(3), 0, 0);
            detail.setTextColor(muted());
            detail.setSingleLine(true); detail.setEllipsize(TextUtils.TruncateAt.END);
            quote = label("", 14);
            quote.setPadding(0, dp(4), 0, 0);
            quote.setMaxLines(2);
            quote.setEllipsize(TextUtils.TruncateAt.END);
            text.addView(item);
            text.addView(detail);
            text.addView(quote);
        }

        void bind(File article, String match, String filter, int textCount) {
            file = article;
            query = match == null ? null : filter;
            if (box != null) box.setChecked(selected.contains(file));
            header.setVisibility(textCount > 0 ? VISIBLE : GONE);
            if (textCount > 0) header.setText(String.format(java.util.Locale.getDefault(), "IN THE TEXT · %d", textCount));
            quote.setVisibility(match == null ? GONE : VISIBLE);
            quote.setText(match);
            JSONObject cached = index.summary(file);
            // A row from an older summary() still shows its title while it is rebuilt.
            title(cached == null ? new JSONObject() : cached);
            if (ReaderDocument.currentSummary(cached)) return;
            int token = generation;
            io.execute(() -> {
                try {
                    JSONObject fresh = DocumentFiles.summary(article);
                    runOnUiThread(() -> {
                        if (token == generation && article.equals(file) && !isFinishing()) title(fresh);
                    });
                } catch (Exception failure) {
                    runOnUiThread(() -> {
                        if (token == generation && article.equals(file)) detail.setText("Couldn't load this item · tap to try again");
                    });
                }
            });
        }

        private void title(JSONObject summary) {
            item.setText(summary.optString("title", "Untitled"));
            String about = summary.optString("detail");
            detail.setText((about.isEmpty() ? "" : about + " · ") + readState(file));
        }
    }

    /** first is a row you long-pressed, which starts out selected. */
    private void startSelection(File first) {
        selecting = true;
        selected.clear();
        if (first != null) selected.add(first);
        offerHidden = copiedOffer.getVisibility() == View.VISIBLE;
        for (View bar : new View[]{libraryBar, linkField, copiedOffer}) bar.setVisibility(View.GONE);
        selectBar.setVisibility(View.VISIBLE);
        updateSelection(deletePill);
        fillLibrary();
    }

    private void endSelection() {
        selecting = false;
        selected.clear();
        selectBar.setVisibility(View.GONE);
        libraryBar.setVisibility(View.VISIBLE);
        linkField.setVisibility(View.VISIBLE);
        if (offerHidden) copiedOffer.setVisibility(View.VISIBLE);
        fillLibrary();
        if (checkShared) { checkShared = false; saveShared(); }
    }

    private void updateSelection(TextView action) {
        action.setText("Delete" + (selected.isEmpty() ? "" : " " + selected.size()));
        for (TextView pill : new TextView[]{action, exportPill}) { pill.setEnabled(!selected.isEmpty()); pill.setAlpha(selected.isEmpty() ? 0.35f : 1); }
    }

    /** Exports the selected items, in library order, as one EPUB book with a chapter for each. */
    private void exportSelection() {
        if (busy || selected.isEmpty()) return;
        ArrayList<String> names = new ArrayList<>();
        for (File file : newestFirst(library())) {
            if (!selected.contains(file)) continue;
            // The book would show the images as missing.
            if (savingImages.contains(file.getName())) { error("Images are still saving. Try again in a moment."); return; }
            names.add(file.getName());
        }
        if (names.isEmpty()) return;
        String title = names.size() == 1 ? fileTitle(summaryTitle(new File(library(), names.get(0))))
            : "xave-" + new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(new Date());
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/epub+zip")
            .putExtra(Intent.EXTRA_TITLE, title + ".epub");
        pendingEpub = names;
        try { startActivityForResult(intent, 4); }
        catch (android.content.ActivityNotFoundException e) { pendingEpub = null; error("This device has no file picker."); }
    }

    private static String summaryTitle(File file) {
        try {
            return new JSONObject(new String(Files.readAllBytes(new File(file + ".meta").toPath()), StandardCharsets.UTF_8)).optString("title");
        } catch (Exception e) { return ""; }
    }

    /** A title as a file name: letters, digits, spaces, and . _ - only, at most 80 characters, or xave. */
    private static String fileTitle(String title) {
        String name = title.replaceAll("[^\\p{L}\\p{N} ._-]", "").trim();
        if (name.isEmpty()) name = "xave";
        return name.substring(0, Math.min(80, name.length()));
    }

    /** Deleting asks nothing, since the library shows Undo afterwards. */
    private void applySelection() {
        if (busy || selected.isEmpty()) return;
        anchorPast(selected);
        deleteSelection(new ArrayList<>(selected));
    }

    /** Anchors the list on the first row on screen that stays, or the nearest one above, so the library keeps your place after going is deleted. */
    private void anchorPast(Set<File> going) {
        rememberLibraryScroll();
        if (libraryAnchor == null) return;
        List<File> files = libraryRows.files;
        int at = files.indexOf(new File(library(), libraryAnchor));
        libraryAnchor = null;
        if (at < 0) return;
        for (int i = at; i < files.size(); i++) if (!going.contains(files.get(i))) { libraryAnchor = files.get(i).getName(); return; }
        for (int i = at - 1; i >= 0; i--) if (!going.contains(files.get(i))) { libraryAnchor = files.get(i).getName(); return; }
    }

    private void deleteSelection(List<File> targets) {
        if (busy) return;
        busy = true;
        int token = generation;
        io.execute(() -> {
            List<File> moved = new ArrayList<>();
            for (File target : targets) {
                try { synchronized (deleting) { moved.add(DocumentFiles.trash(target)); } } catch (Exception ignored) { }
            }
            int missed = targets.size() - moved.size();
            runOnUiThread(() -> {
                // Back while the items move still lands in the library, which then offers Undo for them.
                if (isDestroyed() || token != generation && !"library".equals(mode)) return;
                endUndo();
                trashed = moved;
                showLibrary();
                if (missed > 0) error("Couldn't delete " + missed + " of " + targets.size() + " items.");
            });
        });
    }

    private void undoDelete(View bar) {
        List<File> back = trashed;
        trashed = null;
        screen.removeView(bar);
        if (back == null) return;
        File library = library();
        int token = generation;
        io.execute(() -> {
            List<File> failed = new ArrayList<>();
            for (File file : back) {
                try { synchronized (deleting) { DocumentFiles.untrash(file, library); } } catch (Exception e) { failed.add(file); }
            }
            runOnUiThread(() -> {
                if (token != generation) return;
                // What didn't come back keeps its Undo, to try again.
                if (failed.isEmpty()) { fillLibrary(); if (checkShared) { checkShared = false; saveShared(); } }
                else { trashed = failed; showLibrary(); }
                if (!failed.isEmpty()) error("Couldn't restore " + failed.size() + " of " + back.size() + " items.");
            });
        });
    }

    private void openSaved(File file) { openSaved(file, null); }

    /** find is a search to show the matches of once the item opens. */
    private void openSaved(File file, String find) {
        if (busy) return;
        busy = true;
        if ("library".equals(mode)) rememberLibraryScroll();
        // A text search still running would hold up the item behind it and use up the offset meant for coming back.
        searchRun++;
        load(file, find);
    }

    private void load(File file, String find) { load(file, find, null, false); }

    private void load(File file, String find, Runnable navigate, boolean returning) {
        int token = generation;
        boolean light = !dark, resumes = returning || find != null || pendingHighlight != null || resumes(file);
        io.execute(() -> {
            try {
                // Checked before reading, so a save that finishes its images in between still counts as downloading.
                boolean pending = savingImages.contains(file.getName());
                JSONObject doc = readSavedDocument(file);
                Map<String, ReaderDocument.Picture> pictures = pictures(doc, file, light, resumes);
                Marked marked = marked(notes(), doc, file.getName());
                runOnUiThread(() -> {
                    if (token != generation || isFinishing()) return;
                    if (navigate != null) navigate.run();
                    showReader(doc, file, pictures, false, pending, find, marked);
                });
            } catch (Exception e) {
                runOnUiThread(() -> { if (token == generation) {
                    busy = false;
                    pendingHighlight = null;
                    // Opening it ended the search you were typing.
                    if ("library".equals(mode)) fillLibrary();
                    error("Couldn't open this item.");
                } });
            }
        });
    }

    private JSONObject readSavedDocument(File file) throws Exception {
        return new JSONObject(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
    }

    private void writeSummary(File file, JSONObject doc) throws Exception {
        DocumentFiles.writeSummary(file, doc);
    }

    private void writeAtomic(File file, String text) throws Exception {
        DocumentFiles.writeAtomic(file, text);
    }

    /** A link you paste or share opens its saved copy when there is one, so the library keeps each post once. */
    private void open(String input) {
        String link = ReaderDocument.sharedLink(input);
        String url = link != null ? link : input.trim();
        openLink(url.contains("://") ? url : "https://" + url);
    }

    /** Opens the saved copy of a link, or loads it to save. Unlike shared text, the link is taken whole. */
    private void openLink(String url) {
        url = ReaderDocument.loadable(url);
        String key = ReaderDocument.capturable(url) ? ReaderDocument.postKey(url) : null;
        if (key == null) { openOnline(url); return; }
        if (saving.contains(key)) {
            Toast.makeText(this, "Still saving.\nIt'll appear in your library.", Toast.LENGTH_LONG).show();
            return;
        }
        // Taking the link ends this screen: its automatic save stops, and a capture finishing during the lookup saves in the background.
        autoSave = null;
        int token = ++generation;
        String target = url;
        io.execute(() -> {
            File saved = findSaved(key);
            runOnUiThread(() -> {
                if (token != generation || isFinishing()) return;
                if (saved == null) {
                    if (LocalImport.isPdf(target)) {
                        busy = false;
                        saving.add(key);
                        importLocal(() -> {
                            try { return LocalImport.remotePdf(this, target); } finally { saving.remove(key); }
                        }, PDF_FAILED);
                    } else openOnline(target);
                    return;
                }
                load(saved, null);
                Toast.makeText(this, "Already saved.\nRecapture: ⋮ > Open original", Toast.LENGTH_LONG).show();
            });
        });
    }

    /**
     * The newest saved copy of a post or Article, matched by the source link in each library row's summary, or the
     * article that stands in for a post.
     */
    private File findSaved(String key) { return findSaved(key, false); }

    private File findSaved(String key, boolean includeShortLink) {
        for (File file : newestFirst(library())) {
            try {
                if (index.keys(file, includeShortLink).contains(key)) return file;
            } catch (Exception ignored) { }
        }
        return null;
    }

    /** The post key of every saved item, and of every one still saving, so a list of links can't save a post twice. */
    private Set<String> savedKeys() {
        // Saving before stored, so a save that finishes in between shows up in one of the two.
        Set<String> keys = new HashSet<>(saving);
        keys.addAll(storedKeys());
        return keys;
    }

    /** Posts can link to a saved article through its original t.co address, and find the article that stands in for them. */
    private Set<String> storedKeys() {
        Set<String> keys = new HashSet<>();
        for (File file : newestFirst(library())) {
            try { keys.addAll(index.keys(file, true)); } catch (Exception ignored) { }
        }
        return keys;
    }

    private void openOnline(String input) { openOnline(input, false); }

    /** review opens the page without saving it on load, for links you only meant to look at. */
    private void openOnline(String input, boolean review) {
        String url = input.trim();
        if (!url.contains("://")) url = "https://" + url;
        url = ReaderDocument.loadable(url);
        if (!ReaderDocument.capturable(url)) {
            error("Paste an HTTPS link to a post, article or PDF."); return;
        }
        String video = ReaderDocument.youtubeVideo(url);
        File replaces = "reader".equals(mode) && document != null && url.equals(document.optString("source")) ? currentFile : null;
        WebView resumed = sourceBrowser != null && url.equals(sourceUrl) ? sourceBrowser : null;
        if (resumed != null) sourceBrowser = null;
        else destroySource();
        layout("online"); document = null; currentFile = null; replacing = replaces; checkedKey = ReaderDocument.postKey(url); lookingUp = false;
        // A recapture is for loading more of the page first, so only a new link saves without a tap.
        autoSave = video == null && replaces == null && !review && !getPreferences(0).getBoolean("review", false) ? new AutoSave(SystemClock.uptimeMillis()) : null;
        ((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(screen.getWindowToken(), 0);
        LinearLayout top = bar();
        top.addView(icon("‹", "Back to library", v -> showLibrary()));
        status = label("Loading…", 16); status.setTypeface(Typeface.DEFAULT_BOLD); status.setMaxLines(2);
        top.addView(status, new LinearLayout.LayoutParams(0, -2, 1));
        top.addView(icon("↻", "Reload page", v -> { if (browser != null) { pageFailed = false; browser.reload(); } }));
        top.addView(pill("Capture", true, this::capture));
        tip = label(autoSave != null ? "Saves when the page loads. Touch it to review first." : REVIEW_TIP, 14);
        tip.setTextColor(muted()); screen.addView(tip);
        browser = resumed == null ? new WebView(this) : resumed;
        syncTimers();
        pageFailed = false;
        browser.setBackgroundColor(bg());
        CapturePage.configureOnline(browser);
        if (video != null) {
            if (resumed == null) CapturePage.desktopVideo(browser);
            tip.setText("Expand the description, choose Show transcript, then tap Capture.");
        }
        browser.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String link = request.getUrl().toString();
                if (!ReaderDocument.webUrl(link) || !link.startsWith("https://")) {
                    error("Xave opens only secure (https) pages."); return true;
                }
                return CapturePage.loadPost(view, request);
            }
            @Override public void onPageStarted(WebView view, String url, Bitmap favicon) {
                if (view != browser) return;
                pageFailed = false;
                if (!anyPageFinished) ui.removeCallbacks(poll);
                if (autoSave != null) autoSave.restartCount();
                if ("online".equals(mode)) status.setText("Loading…");
            }
            @Override public void onPageCommitVisible(WebView view, String shown) {
                if (!anyPageFinished && !ReaderDocument.xHost(Uri.parse(shown).getHost())) ready(view, view.getUrl());
            }
            @Override public void onPageFinished(WebView view, String loaded) {
                if (view == browser) anyPageFinished = true;
                ready(view, loaded);
            }
            private void ready(WebView view, String loaded) {
                // A failed load still finishes, so keep its error message instead of polling for posts.
                if (!"online".equals(mode) || view != browser || pageFailed) return;
                // A short link can land on a post that an earlier capture is still saving.
                String key = ReaderDocument.postKey(loaded);
                if (autoSave != null && key != null && saving.contains(key)) {
                    stopAutoSave(REVIEW_TIP);
                    Toast.makeText(MainActivity.this, "Still saving.\nIt'll appear in your library.", Toast.LENGTH_LONG).show();
                }
                if (autoSave != null && key != null && !key.equals(checkedKey) && !saving.contains(key)) {
                    checkedKey = key;
                    lookingUp = true;
                    int token = generation;
                    io.execute(() -> {
                        File saved = findSaved(key);
                        runOnUiThread(() -> {
                            boolean current = token == generation && key.equals(checkedKey);
                            if (current) lookingUp = false;
                            if (saved == null || !current || browser == null || !key.equals(ReaderDocument.postKey(browser.getUrl()))
                                || autoSave == null || busy) return;
                            autoSave = null;
                            openSaved(saved);
                            Toast.makeText(MainActivity.this, "Already saved.\nRecapture: ⋮ > Open original", Toast.LENGTH_LONG).show();
                        });
                    });
                }
                view.evaluateJavascript(collector, null);
                CookieManager.getInstance().flush();
                pollStatus();
            }
            @Override public void onReceivedError(WebView view, WebResourceRequest request, android.webkit.WebResourceError e) {
                if (!request.isForMainFrame()) return;
                pageFailed = true; status.setText("Couldn't load page");
                // You may be waiting on the save elsewhere, so a failed load gets a dialog, not just the status line.
                if (view == browser && autoSave != null) { stopAutoSave(REVIEW_TIP); error("Couldn't load this page. Check your connection and the link."); }
            }
            @Override public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                return renderGone(view);
            }
        });
        screen.addView(browser, new LinearLayout.LayoutParams(-1, 0, 1));
        anyPageFinished = resumed != null;
        if (resumed == null) browser.loadUrl(video == null ? url : "https://www.youtube.com/watch?v=" + video);
        else {
            browser.onResume();
            browser.evaluateJavascript(collector, null);
            pollStatus();
        }
    }

    /** Shows how much of the page the collector has found, so you know when to stop scrolling. */
    private void pollStatus() {
        ui.removeCallbacks(poll);
        if (!foreground && autoSave == null && !"import".equals(mode)) { pollHeld = true; return; }
        if ("bookmarks".equals(mode) && browser != null) { if (choices.getVisibility() != View.VISIBLE) pollBookmarks(); return; }
        if ("import".equals(mode) && browser != null) { pollImport(); return; }
        if (!"online".equals(mode) || browser == null) return;
        WebView page = browser;
        boolean finished = anyPageFinished;
        // Injected on every poll so the count follows you to another post; on the same post the collector keeps its posts.
        if (!busy && !pageFailed) page.evaluateJavascript(collector + "\nwindow.__xaveCollector.summary(" + System.currentTimeMillis() + ")", result -> {
            if (page != browser || busy || pageFailed) return;
            try {
                JSONObject found = new JSONObject(result);
                if (finished) found.put("loaded", true);
                else if (found.optBoolean("early") || found.optBoolean("loaded")) {
                    if (autoSave != null) autoSave.restartCount();
                    return;
                }
                int posts = found.getInt("posts");
                status.setText(found.getBoolean("article") ? "Article loaded"
                    : posts > 0 ? posts + (posts == 1 ? " post loaded" : " posts loaded")
                    : found.getBoolean("status") ? "Loading posts…" : "Ready");
                if (autoSave != null && !lookingUp) {
                    AutoSave.Step step = autoSave.next(found, SystemClock.uptimeMillis());
                    if (step == AutoSave.Step.SCROLL) {
                        tip.setText("Loading the whole thread. Touch the page to stop and look first.");
                        CapturePage.scroll(page, found, ui, poll);
                    } else if (step == AutoSave.Step.PAYWALL) stopAutoSave(found.getBoolean("article")
                        ? "Only the preview loaded. Sign in to save it all, or tap Capture."
                        : "Subscribers only. Sign in on the page, then tap Capture.");
                    else if (step == AutoSave.Step.SAVE) { stopAutoSave(REVIEW_TIP); capture(); }
                }
            } catch (Exception | StackOverflowError ignored) { }
        });
        ui.postDelayed(poll, 1000);
    }

    private void stopAutoSave(String message) {
        autoSave = null;
        tip.setText(message);
    }

    private void capture() {
        if (busy || browser == null) return;
        busy = true;
        int token = generation;
        File replaces = replacing;
        String page = browser.getUrl();
        String userAgent = browser.getSettings().getUserAgentString();
        status.setText("Capturing…");
        // evaluateJavascript returns data only; websites cannot call native app methods.
        WebView view = browser;
        capturing.add(view);
        CapturePage.capture(view, () -> capturing.contains(view) && !isDestroyed(), collector, encoded -> {
            if (capturing.remove(view) && view != browser) view.destroy();
            JSONObject doc = CapturePage.captured(encoded, page);
            if (doc.has("error")) { if (token == generation) { busy = false; error(doc.optString("error")); } return; }
            String source = doc.optString("source");
            Map<String, String> cookies = CapturePage.imageCookies(doc.optJSONArray("blocks"), source);
            // A recapture's links were followed when it was first saved.
            if (replaces == null && !ReaderDocument.linkedPages(doc).isEmpty()) { followLinks(doc, cookies, userAgent, token); return; }
            if (replaces == null) { save(doc, cookies, userAgent, null, token); return; }
            // On captures, not io, because io stops when this screen closes and the recapture must still save.
            captures.execute(() -> {
                JSONObject old;
                try { old = readSavedDocument(replaces); } catch (Exception e) { old = null; }
                JSONObject saved = old;
                runOnUiThread(() -> {
                    // Tapping through to another post on X and capturing it saves that post alongside, never over, this one.
                    if (saved == null || !Objects.equals(ReaderDocument.postKey(saved.optString("source")), ReaderDocument.postKey(source))) {
                        save(doc, cookies, userAgent, null, token);
                    } else if (ReaderDocument.postCount(doc) >= ReaderDocument.postCount(saved)
                            && ReaderDocument.imageCount(doc, saved) >= ReaderDocument.imageCount(saved)) {
                        save(doc, cookies, userAgent, replaces, token);
                    } else if (token != generation) {
                        save(doc, cookies, userAgent, null, replaces, token, null, null);
                    } else {
                        show(new AlertDialog.Builder(this)
                            .setTitle("Replace saved copy?").setMessage("Your saved copy has " + size(saved, saved) + ". This capture has " + size(doc, saved) + ".")
                            .setNegativeButton("Keep both", (d,w) -> save(doc, cookies, userAgent, null, replaces, token, null, null))
                            .setPositiveButton("Replace", (d,w) -> save(doc, cookies, userAgent, replaces, token))
                            .setOnCancelListener(d -> busy = false));
                    }
                });
            });
        });
    }

    private static String size(JSONObject doc, JSONObject saved) {
        int posts = ReaderDocument.postCount(doc), images = ReaderDocument.imageCount(doc, saved);
        String pictures = images + (images == 1 ? " image" : " images");
        return posts == 0 ? pictures : posts + (posts == 1 ? " post" : " posts") + " and " + pictures;
    }

    private void save(JSONObject doc, Map<String, String> cookies, String userAgent, File replaces, int token) {
        save(doc, cookies, userAgent, replaces, replaces, token, null, null);
    }

    /**
     * Downloads the images and writes the capture. It finishes even if you leave the screen, so no save is lost silently.
     * With written, it saves in the background, as an import does, and tells written the stored file, or null when the
     * text couldn't be stored. earlier is the copy it replaces or joins, whose highlights both share, so an image in both
     * gets the same name. queued is a shared link whose post this is, noted on the queue with the file it saves as.
     */
    private void save(JSONObject doc, Map<String, String> cookies, String userAgent, File replaces, File earlier, int screenToken,
            java.util.function.Consumer<File> written, String queued) {
        boolean open = written == null;
        int token = open ? screenToken : -1;
        if (token == generation) status.setText("Saving…");
        Context app = getApplicationContext();
        String key = ReaderDocument.postKey(doc.optString("source"));
        if (key != null) saving.add(key);
        boolean light = !dark;
        File staging = staging();
        captures.execute(() -> {
            JSONObject before = null;
            if (earlier != null) {
                try {
                    before = readSavedDocument(earlier);
                    if (replaces != null) ReaderDocument.keepLinks(before, doc);
                    // Stored with the text, so images a save stopped by Android still lacks get these names on a retry.
                    ImageDownloads.plan(doc, before);
                } catch (Exception ignored) { }
            }
            JSONObject shared = before;
            File file = new File(library(), UUID.randomUUID() + ".json");
            // Noted before the post is written, so a link whose save Android cuts short still resumes this post's links.
            if (queued != null) try { new ShareQueue(getFilesDir()).stored(queued, file); } catch (Exception ignored) { }
            // Marked before the text is stored, so a reader that opens the text as soon as it appears waits for the images.
            boolean images = ReaderDocument.imageCount(doc) > 0;
            if (images) savingImages.add(file.getName());
            try {
                // The text is written first so Android closing Xave mid-download keeps it.
                JSONObject textOnly;
                try {
                    String text = doc.toString();
                    writeAtomic(file, text);
                    try { writeSummary(file, doc); } catch (Exception ignored) { }
                    // The reader gets its own copy, since the downloads below write each image's file name into doc.
                    textOnly = new JSONObject(text);
                    if (!open) runOnUiThread(() -> written.accept(file));
                } catch (Exception e) {
                    try { DocumentFiles.delete(file); } catch (Exception ignored) { }
                    runOnUiThread(() -> {
                        if (!open) written.accept(null);
                        else if (token == generation) { busy = false; error("Couldn't save this capture. Check available storage."); }
                        else Toast.makeText(app, "Couldn't save.\nCheck available storage.", Toast.LENGTH_LONG).show();
                    });
                    return;
                }
                // The text is enough to start reading, so the reader opens on it if the images take longer than READER_WAIT_MS,
                // and they appear once they download.
                AtomicBoolean opened = new AtomicBoolean(!open);
                Runnable early = () -> {
                    if (!opened.getAndSet(true) && token == generation && !isFinishing()) showReader(textOnly, file, new HashMap<>(), true, images, null);
                };
                if (open) ui.postDelayed(early, images ? READER_WAIT_MS : 0);
                // Folders earlier downloads left behind, when the app was killed or a late download wrote into one.
                clear(staging.getParentFile());
                List<String> downloaded = ImageDownloads.save(doc, cookies, userAgent, Collections.emptyMap(), staging,
                    (finished, count) -> runOnUiThread(() -> {
                        MainActivity now = onScreen.get();
                        if (open && now != null) now.showSavingProgress(file, finished, count);
                    }));
                JSONObject saved;
                try {
                    synchronized (deleting) {
                        // Deleted while its images downloaded; rewriting it would bring it back.
                        if (!file.exists()) return;
                        moveIn(shared == null ? downloaded : DocumentFiles.matchNames(shared, doc, staging, DocumentFiles.images(earlier), downloaded),
                            staging, DocumentFiles.images(file));
                        String stored = doc.toString();
                        writeAtomic(file, stored);
                        // A copy, since a download cancelled at the time limit can still be finishing with doc.
                        saved = new JSONObject(stored);
                    }
                } catch (Exception e) {
                    savingImages.remove(file.getName());
                    runOnUiThread(() -> {
                        MainActivity now = onScreen.get();
                        if (!opened.getAndSet(true) && token == generation && !isFinishing()) {
                            ui.removeCallbacks(early);
                            showReader(textOnly, file, new HashMap<>(), true, false, null);
                        } else if (now != null && now.reading(file)) now.showSavedImages(file, textOnly);
                        if (now != null && now.reading(file)) now.error("Saved without images. Check available storage.");
                        else Toast.makeText(app, "Saved without images.\nCheck available storage.", Toast.LENGTH_LONG).show();
                    });
                    return;
                }
                if (replaces != null) {
                    try {
                        boolean lacks;
                        synchronized (deleting) {
                            lacks = replaces.isFile() && DocumentFiles.lacksSaved(readSavedDocument(replaces), saved, DocumentFiles.images(replaces));
                            if (file.isFile() && !lacks) DocumentFiles.delete(replaces);
                        }
                        if (lacks) ui.post(() -> Toast.makeText(app, "Kept both copies.\nSome images are only in the old one.", Toast.LENGTH_LONG).show());
                        if (!replaces.exists()) getPreferences(0).edit().remove("position:" + replaces.getName())
                            .remove("updated:" + replaces.getName()).apply();
                    } catch (Exception e) {
                        ui.post(() -> Toast.makeText(app, "Couldn't finish replacing the old copy.", Toast.LENGTH_LONG).show());
                    }
                }
                Map<String, ReaderDocument.Picture> pictures = opened.get() ? null : pictures(saved, file, light, resumes(file));
                savingImages.remove(file.getName());
                runOnUiThread(() -> {
                    MainActivity now = onScreen.get();
                    if (!opened.getAndSet(true) && token == generation && !isFinishing()) {
                        ui.removeCallbacks(early);
                        showReader(saved, file, pictures, true, false, null);
                    } else {
                        if (now != null && images) now.showSavedImages(file, saved);
                        // You left the reader, or the capture screen before it opened, so confirm the save wherever you are now.
                        if (open && (now == null || !now.reading(file))) Toast.makeText(app, ReaderDocument.savedMessage(saved), Toast.LENGTH_SHORT).show();
                    }
                    if (now != null && "library".equals(now.mode) && !now.isDestroyed()) now.fillLibrary();
                });
            } finally {
                savingImages.remove(file.getName());
                clear(staging);
                if (key != null) saving.remove(key);
            }
        });
    }

    /** Saves the links shared with "Xave later", the way bookmarks import, when you open Xave on the library. */
    private void saveShared() {
        // Restoring a reader opens it from the library screen, so the check waits until you're back there. Saving leaves
        // the library, which would end Undo or a selection, so it also waits while either shows.
        if (!"library".equals(mode) || busy || selecting || trashed != null && !trashed.isEmpty()) { checkShared = true; return; }
        ShareQueue queue = new ShareQueue(getFilesDir());
        int token = generation;
        queueing.execute(() -> {
            List<String> links;
            try { links = queue.links(); } catch (Exception e) { return; }
            if (links.isEmpty()) return;
            // Before the stored files, so a save that finishes in between shows up in one of the two.
            Set<String> savingNow = new HashSet<>(saving);
            Set<String> stored = storedKeys();
            Set<String> known = new HashSet<>(stored);
            known.addAll(savingNow);
            List<String> done = new ArrayList<>();
            List<JSONObject> items = new ArrayList<>();
            for (String link : links) {
                String key = ReaderDocument.postKey(link);
                String storedAs;
                try { storedAs = queue.storedAs(link); } catch (Exception e) { storedAs = null; }
                // A short link that led to the post it stored answers to neither key, so its note on the queue counts too.
                if (stored.contains(key) || storedAs != null && new File(library(), storedAs).isFile()) {
                    // The background can store a post and stop before the pages it links to, which then save here.
                    List<JSONObject> resumed = unsavedLinks(key, link, known, storedAs);
                    if (resumed == null) continue;
                    if (resumed.isEmpty()) done.add(link); else items.addAll(resumed);
                    continue;
                }
                // Another capture of it is saving now, and the link stays queued in case that save never finishes.
                if (savingNow.contains(key)) continue;
                // Shown while it saves.
                String shown = ReaderDocument.shortLink(link);
                try { items.add(new JSONObject().put("url", link).put("author", "").put("text", shown).put("shared", true)); }
                catch (Exception ignored) { }
            }
            try { queue.remove(done); } catch (Exception ignored) { }
            runOnUiThread(() -> {
                if (items.isEmpty() || isFinishing()) return;
                // You left the library while the queue was read, or no network means no link would load, so it starts the
                // next time the library shows.
                if (token != generation || !"library".equals(mode) || busy || selecting || trashed != null && !trashed.isEmpty()
                    || getSystemService(ConnectivityManager.class).getActiveNetwork() == null) { checkShared = true; return; }
                importKnown = known;
                importStored = stored;
                runImport(items, null, null, null);
            });
        });
    }

    /**
     * The import items for the pages a stored post links to that known doesn't have. Two posts that link to one page each
     * load it, so the article stands in for both. A post that saving the link stored, as storedAs, gives way to an article
     * among them, at once when the library has them all; then the link leaves the queue with that, and this returns null.
     */
    private List<JSONObject> unsavedLinks(String key, String link, Set<String> known, String storedAs) {
        File ours = storedAs == null ? null : new File(library(), storedAs);
        File file = ours != null && ours.isFile() ? ours : findSaved(key, true);
        JSONObject post;
        try { post = file == null ? null : readSavedDocument(file); } catch (Exception e) { post = null; }
        if (post == null) return new ArrayList<>();
        boolean replaceable = file.equals(ours) && ReaderDocument.givesWay(post);
        String author = post.optString("title").replaceFirst("^@(\\S+).*", "$1");
        List<JSONObject> items = linkedItems(post, author, known, replaceable ? post.optString("source") : null);
        if (items.isEmpty()) {
            if (!replaceable) return items;
            dropReplaced(file, link, Collections.emptyList());
            return null;
        }
        try {
            JSONObject stored = new JSONObject().put("url", link).put("author", author).put("text", ReaderDocument.shortLink(link))
                .put("shared", true).put("stored", true);
            if (replaceable) stored.put("file", file.getName()).put("found", ReaderDocument.linkedPages(post).size() > items.size());
            items.add(0, stored);
        } catch (Exception e) { return new ArrayList<>(); }
        return items;
    }

    /** X's bookmarks page, where you scroll to list older bookmarks, then choose the ones to import. */
    private void showBookmarks() {
        destroySource();
        layout("bookmarks"); document = null; currentFile = null;
        listed.clear(); chosen.clear();
        LinearLayout top = bar();
        top.addView(icon("‹", "Back", v -> { if (choices.getVisibility() == View.VISIBLE) showBookmarkPage(); else showLibrary(); }));
        status = label("Loading bookmarks…", 16); status.setTypeface(Typeface.DEFAULT_BOLD); status.setMaxLines(2);
        top.addView(status, new LinearLayout.LayoutParams(0, -2, 1));
        TextView reload = icon("↻", "Reload page", v -> { if (browser != null) browser.reload(); });
        reload.setTag("reload");
        top.addView(reload);
        choose = pill("Choose", true, () -> { if (choices.getVisibility() == View.VISIBLE) startImport(); else chooseBookmarks(); });
        top.addView(choose);
        tip = label("Scroll to load older bookmarks, then tap Choose.", 14);
        tip.setTextColor(muted()); screen.addView(tip);
        browser = new WebView(this);
        syncTimers();
        browser.setBackgroundColor(bg());
        CapturePage.configureOnline(browser);
        browser.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String link = request.getUrl().toString();
                if (!ReaderDocument.webUrl(link) || !link.startsWith("https://")) {
                    error("Xave opens only secure (https) pages."); return true;
                }
                return false;
            }
            @Override public void onPageStarted(WebView view, String url, Bitmap favicon) {
                if (view != browser) return;
                pageFailed = false;
                if ("bookmarks".equals(mode)) status.setText("Loading bookmarks…");
            }
            @Override public void onPageFinished(WebView view, String url) {
                if (!"bookmarks".equals(mode) || view != browser || pageFailed) return;
                CookieManager.getInstance().flush();
                pollStatus();
            }
            @Override public void onReceivedError(WebView view, WebResourceRequest request, android.webkit.WebResourceError e) {
                if (!request.isForMainFrame() || view != browser) return;
                pageFailed = true; status.setText("Couldn't load page");
            }
            @Override public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                return renderGone(view);
            }
        });
        screen.addView(browser, new LinearLayout.LayoutParams(-1, 0, 1));
        choices = new ScrollView(this);
        choices.setVisibility(View.GONE);
        screen.addView(choices, new LinearLayout.LayoutParams(-1, 0, 1));
        browser.loadUrl("https://x.com/i/bookmarks");
    }

    /** Adds the bookmarks the page lists now to the ones it listed before, which X may have scrolled away. */
    private void pollBookmarks() {
        WebView page = browser;
        page.evaluateJavascript(collector + "\nwindow.__xaveCollector.bookmarks()", result -> {
            if (page != browser || pageFailed || choices.getVisibility() == View.VISIBLE) return;
            try {
                JSONArray found = new JSONArray((String) new JSONTokener(result).nextValue());
                for (int i = 0; i < found.length(); i++) {
                    JSONObject given = found.getJSONObject(i);
                    // X's page writes this list, so only what it shows comes through; the import keeps its own state on each item.
                    JSONObject bookmark = new JSONObject().put("url", given.getString("url")).put("author", given.optString("author"))
                        .put("text", given.optString("text")).put("article", given.optBoolean("article"));
                    JSONObject kept = listed.get(bookmark.getString("url"));
                    if (kept == null || bookmark.optString("text").length() > kept.optString("text").length()) listed.put(bookmark.getString("url"), bookmark);
                }
            } catch (Exception | StackOverflowError ignored) { }
            int count = listed.size();
            status.setText(count > 0 ? count + (count == 1 ? " bookmark found" : " bookmarks found")
                : bookmarksPage(page.getUrl()) ? "Loading bookmarks…" : "Sign in to see bookmarks");
        });
        ui.postDelayed(poll, 1000);
    }

    /** Whether a link is X's bookmarks page, which X now shows as the Bookmarks tab of its History page. */
    private static boolean bookmarksPage(String url) {
        if (url == null) return false;
        Uri link = Uri.parse(url);
        return ReaderDocument.xHost(link.getHost()) && String.valueOf(link.getPath()).matches("/i/(bookmarks(/\\d+)?|history)/?");
    }

    /** Swaps the page for a list of the bookmarks it listed, each marked when the library already has it. */
    private void chooseBookmarks() {
        if (listed.isEmpty()) {
            Toast.makeText(this, "No bookmarks found yet.\nWait for them to load.", Toast.LENGTH_LONG).show();
            return;
        }
        List<JSONObject> shown = new ArrayList<>(listed.values());
        int token = generation;
        io.execute(() -> {
            Set<String> saved = savedKeys();
            runOnUiThread(() -> { if (token == generation && !isFinishing()) showChoices(shown, saved); });
        });
    }

    private void showChoices(List<JSONObject> shown, Set<String> saved) {
        browser.setVisibility(View.GONE); tip.setVisibility(View.GONE); screen.findViewWithTag("reload").setVisibility(View.GONE);
        choices.setVisibility(View.VISIBLE); choices.removeAllViews();
        LinearLayout entries = new LinearLayout(this); entries.setOrientation(LinearLayout.VERTICAL);
        choices.addView(entries);
        Map<String, CheckBox> boxes = new LinkedHashMap<>();
        int have = 0;
        for (JSONObject bookmark : shown) if (saved.contains(ReaderDocument.postKey(bookmark.optString("url")))) have++;
        chosen.removeIf(url -> saved.contains(ReaderDocument.postKey(url)));
        importKnown = saved;
        status.setText("Choose bookmarks");
        LinearLayout head = new LinearLayout(this); head.setGravity(Gravity.BOTTOM);
        entries.addView(head);
        section(head, shown.size() + " found" + (have > 0 ? " · " + have + " already saved" : ""));
        head.getChildAt(0).setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        TextView all = label("Select all", 15);
        all.setTypeface(Typeface.DEFAULT_BOLD); all.setPadding(dp(12), dp(18), 0, dp(4));
        announceAsButton(all);
        head.addView(all);
        for (JSONObject bookmark : shown) {
            String url = bookmark.optString("url");
            boolean done = saved.contains(ReaderDocument.postKey(url));
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL); row.setPadding(0, dp(12), 0, dp(12));
            CheckBox box = new CheckBox(this);
            box.setClickable(false); box.setButtonTintList(ColorStateList.valueOf(fg()));
            box.setChecked(chosen.contains(url)); box.setEnabled(!done);
            row.addView(box);
            LinearLayout text = new LinearLayout(this); text.setOrientation(LinearLayout.VERTICAL);
            TextView item = label(headline(bookmark), 18);
            item.setPadding(0, 0, 0, 0); clamp(item);
            TextView detail = label("@" + bookmark.optString("author") + (bookmark.optBoolean("article") ? " · Article" : "")
                + (done ? " · Already saved" : ""), 14);
            detail.setPadding(0, dp(3), 0, 0); detail.setTextColor(muted());
            text.addView(item); text.addView(detail);
            row.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
            if (done) row.setAlpha(0.5f);
            else {
                boxes.put(url, box);
                row.setOnClickListener(v -> {
                    box.setChecked(!box.isChecked());
                    if (box.isChecked()) chosen.add(url); else chosen.remove(url);
                    updateChoice(all, boxes.size());
                });
            }
            entries.addView(row);
            divider(entries);
        }
        all.setOnClickListener(v -> {
            boolean select = chosen.size() < boxes.size();
            for (Map.Entry<String, CheckBox> entry : boxes.entrySet()) {
                entry.getValue().setChecked(select);
                if (select) chosen.add(entry.getKey()); else chosen.remove(entry.getKey());
            }
            updateChoice(all, boxes.size());
        });
        updateChoice(all, boxes.size());
    }

    private void updateChoice(TextView all, int choosable) {
        all.setText(choosable > 0 && chosen.size() == choosable ? "Deselect all" : "Select all");
        all.setVisibility(choosable > 0 ? View.VISIBLE : View.GONE);
        choose.setText("Import" + (chosen.isEmpty() ? "" : " " + chosen.size()));
        choose.setEnabled(!chosen.isEmpty()); choose.setAlpha(chosen.isEmpty() ? 0.35f : 1);
    }

    /** Back from the list to the bookmarks page, to list more of them. */
    private void showBookmarkPage() {
        choices.setVisibility(View.GONE);
        browser.setVisibility(View.VISIBLE); tip.setVisibility(View.VISIBLE); screen.findViewWithTag("reload").setVisibility(View.VISIBLE);
        choose.setText("Choose"); choose.setEnabled(true); choose.setAlpha(1);
        pollStatus();
    }

    /**
     * Saves each chosen bookmark in turn, the way a link saves on load, scrolling a thread to load its posts. After a post
     * saves, the pages it links to load in turn, and those that are Substack or blog posts save in place of a short one.
     */
    private void startImport() {
        List<JSONObject> queue = new ArrayList<>();
        List<JSONObject> shown = new ArrayList<>(listed.values());
        for (int i = shown.size() - 1; i >= 0; i--) if (chosen.contains(shown.get(i).optString("url"))) queue.add(shown.get(i));
        if (queue.isEmpty()) return;
        runImport(queue, null, null, null);
    }

    /**
     * Saves a post that links off X, then opens each link in turn, as an import does, and saves the Substack and blog
     * posts among them. The first article among them opens at the end in place of a post that gives way to it, or else
     * the post.
     */
    private void followLinks(JSONObject post, Map<String, String> cookies, String userAgent, int token) {
        status.setText("Saving…");
        // On captures, not io, because io stops when this screen closes and the post must still save.
        captures.execute(() -> {
            Set<String> known = savedKeys();
            runOnUiThread(() -> {
                importKnown = known;
                // Once you leave, the post saves on its own, as any capture does.
                if (token != generation || isFinishing()) { save(post, cookies, userAgent, null, token); return; }
                String author = post.optString("title").replaceFirst("^@(\\S+).*", "$1");
                runImport(linkedItems(post, author, importKnown, post.optString("source")), post, cookies, userAgent);
            });
        });
    }

    /**
     * The import items for a saved post's links that known doesn't have, each marked "linked". With fromPost, the link of
     * a post this capture saved, the articles among them stand in for one that gives way: those the library has now, and
     * each one saved.
     */
    private List<JSONObject> linkedItems(JSONObject doc, String author, Set<String> known, String fromPost) {
        List<JSONObject> items = new ArrayList<>();
        List<String> found = new ArrayList<>();
        boolean standsIn = fromPost != null && ReaderDocument.givesWay(doc);
        for (Map.Entry<String, String> link : ReaderDocument.linkedPages(doc).entrySet()) {
            String key = ReaderDocument.postKey(link.getKey());
            if (known.contains(key)) { found.add(key); continue; }
            try {
                JSONObject item = new JSONObject().put("url", link.getKey()).put("author", author).put("text", link.getValue()).put("linked", true);
                if (standsIn) item.put("post", fromPost);
                items.add(item);
            } catch (Exception ignored) { }
        }
        if (standsIn) standIn(found, fromPost);
        return items;
    }

    /** Has the articles saved under these keys stand in for post, so a link to the post finds them. */
    private void standIn(List<String> keys, String post) {
        if (keys.isEmpty()) return;
        // On captures, after the saves of those articles, and since io stops when this screen closes.
        captures.execute(() -> {
            for (String key : keys) {
                File article = findSaved(key, true);
                if (article == null) continue;
                synchronized (deleting) {
                    try {
                        if (ReaderDocument.article(DocumentFiles.summary(article).optString("source"))) DocumentFiles.addFromPost(article, post);
                    } catch (Exception ignored) { }
                }
            }
        });
    }

    /**
     * Deletes a post this capture saved, as deleting it from the library would, once an article its links led to stands in
     * for it. Runs on captures, after the saves of the post's links. link is the shared link that saved the post, which
     * leaves the queue once that's decided. resolved holds the keys of pages its links reached through a redirect.
     */
    private void dropReplaced(File post, String link, Collection<String> resolved) {
        Context app = getApplicationContext();
        ShareQueue queue = link == null ? null : new ShareQueue(getFilesDir());
        captures.execute(() -> {
            boolean dropped;
            synchronized (deleting) {
                // A reader showing the post serves its images from disk, so the post stays.
                try {
                    Set<String> keys = new LinkedHashSet<>(resolved);
                    for (String page : ReaderDocument.linkedPages(readSavedDocument(post)).keySet()) keys.add(ReaderDocument.postKey(page));
                    List<File> linked = new ArrayList<>();
                    for (String key : keys) {
                        File found = key == null ? null : findSaved(key, true);
                        if (found != null) linked.add(found);
                    }
                    dropped = !hasOpenReader(post) && DocumentFiles.dropReplaced(post, linked);
                } catch (Exception e) { dropped = false; }
            }
            // Only now, so Xave closing before this point leaves the link queued to finish next time.
            if (queue != null) try { queue.remove(Collections.singletonList(link)); } catch (Exception ignored) { }
            if (!dropped) return;
            readingPreferences(app).edit().remove("position:" + post.getName()).remove("updated:" + post.getName()).apply();
            ui.post(() -> {
                MainActivity now = onScreen.get();
                if (now != null && "library".equals(now.mode) && !now.isDestroyed()) now.fillLibrary();
            });
        });
    }

    /** Runs queue, bookmarks or a post's links. With post, saves it first and opens what saved at the end. */
    private void runImport(List<JSONObject> queue, JSONObject post, Map<String, String> cookies, String userAgent) {
        layout("import"); document = null; currentFile = null;
        // The page has to stay on screen to load, so a screen that goes dark would stall the import.
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        importRun++;
        importing = queue; importAt = 0; imported = 0; importedLinked = 0; importFailed.clear(); importForgotten.clear(); importResolved.clear(); importWriting = 0; importEnding = false;
        importShared = post == null && queue.get(0).optBoolean("shared"); importDiscard = false;
        following = post; importPost = null; importArticle = null; importLanding = false;
        LinearLayout top = bar();
        top.addView(icon("‹", post == null ? "Stop importing" : "Stop saving links", v -> stopImport()));
        status = label("", 16); status.setTypeface(Typeface.DEFAULT_BOLD); status.setMaxLines(2);
        top.addView(status, new LinearLayout.LayoutParams(0, -2, 1));
        top.addView(pill("Stop", false, this::stopImport));
        tip = label("", 14); tip.setTextColor(muted()); tip.setMaxLines(2); tip.setEllipsize(TextUtils.TruncateAt.END);
        screen.addView(tip);
        browser = new WebView(this);
        syncTimers();
        browser.setBackgroundColor(bg());
        CapturePage.configureOnline(browser);
        // A tap could lead the import away from the page it's saving, which it would then save in its place, so the page
        // takes none while Stop stays available.
        browser.setOnTouchListener((v, e) -> true);
        browser.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String link = request.getUrl().toString();
                if (!ReaderDocument.webUrl(link) || !link.startsWith("https://")) return true;
                if (request.isForMainFrame() && request.hasGesture()) return true;
                return CapturePage.loadPost(view, request);
            }
            @Override public void onPageStarted(WebView view, String url, Bitmap favicon) {
                if (view == browser && !"t.co".equalsIgnoreCase(Uri.parse(url).getHost())) importStarted = importLoads;
            }
            @Override public void onReceivedError(WebView view, WebResourceRequest request, android.webkit.WebResourceError e) {
                if (!request.isForMainFrame() || view != browser || !"import".equals(mode) || busy || importEnding || importLanding || importAt >= importing.size()) return;
                // A load the next bookmark cut short can still report its error, so only this bookmark's own link counts.
                // A linked page's link redirects, so for it, any page but the one it left counts.
                JSONObject item = importing.get(importAt);
                String failed = ReaderDocument.postKey(request.getUrl().toString());
                if (redirects(item) ? Objects.equals(failed, ReaderDocument.postKey(importLeft))
                    : !Objects.equals(failed, ReaderDocument.postKey(item.optString("url")))) return;
                skipUnloaded(item.optBoolean("linked") ? "Linked page couldn't load. Check your connection."
                    : "Page couldn't load. Check your connection.");
            }
            @Override public void onReceivedHttpError(WebView view, WebResourceRequest request, android.webkit.WebResourceResponse response) {
                if (!request.isForMainFrame() || view != browser || !"import".equals(mode) || importAt >= importing.size()) return;
                // X's pages don't tell the capture script their status, so an X that's busy or down shows only here.
                // As in onReceivedError, a link that redirects counts any page but the one it left, such as a t.co link's X post.
                JSONObject item = importing.get(importAt);
                String page = ReaderDocument.postKey(request.getUrl().toString());
                if (redirects(item) ? !Objects.equals(page, ReaderDocument.postKey(importLeft))
                    : Objects.equals(page, ReaderDocument.postKey(item.optString("url"))))
                    importHttpStatus = response.getStatusCode();
            }
            @Override public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                return renderGone(view);
            }
        });
        screen.addView(browser, new LinearLayout.LayoutParams(-1, 0, 1));
        if (post != null) {
            importWriting++;
            int run = importRun;
            save(post, cookies, userAgent, null, null, generation, file -> {
                if (run != importRun) return;
                importWriting--;
                importPost = file;
                if (importWriting == 0 && importEnding && !isDestroyed()) finishImport();
            }, null);
        }
        importNext();
    }

    private void importNext() {
        ui.removeCallbacks(poll);
        busy = false;
        if (importEnding) return;
        if (importAt >= importing.size()) { finishImport(); return; }
        JSONObject bookmark = importing.get(importAt);
        if (bookmark.optBoolean("stored")) { imported++; importAt++; importNext(); return; }
        importLoads++;
        importHttpStatus = 0;
        importStep = new AutoSave(SystemClock.uptimeMillis(), true);
        importLeft = browser.getUrl();
        if (following != null) {
            status.setText("Checking links · " + (importAt + 1) + " of " + importing.size());
            tip.setText("Opening link: " + headline(bookmark));
        } else {
            status.setText("Saving " + bookmarks(importAt + 1) + " of " + bookmarks(importing.size()));
            String author = bookmark.optString("author");
            tip.setText(author.isEmpty() ? headline(bookmark) : (bookmark.optBoolean("linked") ? "Linked from @" : "@") + author + ": " + headline(bookmark));
        }
        String url = bookmark.optString("url");
        String resolved = bookmark.optBoolean("linked") ? importResolved.get(url) : null;
        if (resolved != null) {
            if (bookmark.has("post")) {
                try { bookmark.put("article", resolved); } catch (Exception ignored) { }
                standIn(Collections.singletonList(resolved), bookmark.optString("post"));
            }
            int next = ++importAt;
            int run = importRun;
            ui.post(() -> {
                if (run == importRun && next == importAt && "import".equals(mode) && !isDestroyed()) importNext();
            });
            return;
        }
        if (LocalImport.isPdf(url)) {
            importPdfLink(bookmark, url);
            return;
        }
        if (ReaderDocument.youtubeVideo(url) != null) {
            if (!bookmark.optBoolean("linked")) addFailure(bookmark, "Open the video and choose Show transcript before capturing.");
            int next = ++importAt;
            int run = importRun;
            ui.post(() -> {
                if (run == importRun && next == importAt && "import".equals(mode) && !isDestroyed()) importNext();
            });
            return;
        }
        browser.loadUrl(ReaderDocument.loadable(url));
        ui.postDelayed(poll, 1000);
    }

    private void importPdfLink(JSONObject bookmark, String url) {
        String key = ReaderDocument.postKey(url);
        int run = importRun;
        busy = true;
        importWriting++;
        saving.add(key);
        captures.execute(() -> {
            // The background job may have been rendering this PDF when the library took over its queue.
            File file = findSaved(key);
            String unsavable = null;
            if (file == null) {
                try { file = LocalImport.remotePdf(this, url); }
                catch (LocalImport.Unsavable e) { unsavable = e.getMessage(); }
                catch (Exception ignored) { }
            }
            saving.remove(key);
            File saved = file;
            String reason = unsavable;
            runOnUiThread(() -> {
                if (saved != null && bookmark.optBoolean("shared")) unqueue(Collections.singletonList(url));
                if (run != importRun || isDestroyed() || !"import".equals(mode)) return;
                // Only now, so stopping during the download still counts this link as unsaved.
                importAt++;
                importWriting--;
                if (saved == null) {
                    if (reason == null) try { bookmark.put("retry", true); } catch (Exception ignored) { }
                    addFailure(bookmark, reason != null ? reason : "Couldn't save the PDF this time. Check the connection and available storage.");
                } else {
                    importStored.add(key);
                    importKnown.add(key);
                    if (bookmark.optBoolean("linked")) importedLinked++;
                    else imported++;
                }
                if (importEnding) {
                    if (importWriting == 0) finishImport();
                } else importNext();
            });
        });
    }

    /** How many of the first end items in the import are bookmarks rather than pages they link to. */
    private int bookmarks(int end) {
        int count = 0;
        for (int i = 0; i < end; i++) if (!importing.get(i).optBoolean("linked")) count++;
        return count;
    }

    /** A bookmark's text or Article title on one line, or its author when X showed neither. */
    private static String headline(JSONObject bookmark) {
        String words = bookmark.optString("text").replaceAll("\\s+", " ").trim();
        return words.isEmpty() ? "Post by @" + bookmark.optString("author") : words;
    }

    private void pollImport() {
        WebView page = browser;
        int load = importLoads;
        JSONObject item = importing.get(importAt);
        boolean linked = item.optBoolean("linked");
        String key = ReaderDocument.postKey(item.optString("url"));
        // A link to another X post isn't an article. Xave saves the posts you bookmark, not the ones they link to.
        if (linked && !busy && linkedOpened(page.getUrl()) && ReaderDocument.xHost(Uri.parse(page.getUrl()).getHost())) {
            importAt++; importNext(); return;
        }
        // Away from Xave the page stops loading, so the bookmark's time to load starts over on return.
        if (!foreground) importStep = new AutoSave(SystemClock.uptimeMillis(), true);
        else if (!busy) page.evaluateJavascript(collector + "\nwindow.__xaveCollector.summary(" + System.currentTimeMillis() + ")", result -> {
            if (page != browser || load != importLoads || busy) return;
            JSONObject found;
            try { found = new JSONObject(result); } catch (Exception | StackOverflowError e) { found = new JSONObject(); }
            // Until the bookmark's own page loads, the summary describes the page before it.
            boolean opened = redirects(item) ? linkedOpened(page.getUrl()) : Objects.equals(key, ReaderDocument.postKey(page.getUrl()));
            if (!opened) found = new JSONObject();
            AutoSave.Step step = importStep.next(found, SystemClock.uptimeMillis());
            if (step == AutoSave.Step.SCROLL) CapturePage.scroll(page, found, ui, poll);
            else if (step == AutoSave.Step.SAVE) importCapture(found, opened);
            // No one is there to sign in, so a paid post waits in the list of what didn't save.
            else if (step == AutoSave.Step.PAYWALL) skipBookmark((linked ? "The linked post" : "This post") + " is for paid subscribers. Open it, sign in, then tap Capture.");
        });
        ui.postDelayed(poll, 1000);
    }

    /** Whether an item can open on a page other than its link: a linked page, or a shared link off X, which can redirect. */
    private static boolean redirects(JSONObject item) {
        return item.optBoolean("linked") || item.optBoolean("shared") && !ReaderDocument.xHost(Uri.parse(item.optString("url")).getHost());
    }

    /** Whether a linked page has replaced the one before it. Its t.co link shows a redirect page of X's own first. */
    private boolean linkedOpened(String url) {
        return importStarted == importLoads && url != null && !"t.co".equalsIgnoreCase(Uri.parse(url).getHost());
    }

    /** found is the page's last summary, which says why a capture failed better than the collector's advice to retry. */
    private void importCapture(JSONObject found, boolean opened) {
        busy = true;
        WebView page = browser;
        int load = importLoads;
        JSONObject bookmark = importing.get(importAt);
        String url = page.getUrl();
        String userAgent = page.getSettings().getUserAgentString();
        CapturePage.capture(page, () -> page == browser && !isDestroyed(), collector, encoded -> {
            if (page != browser || load != importLoads) return;
            JSONObject doc = CapturePage.captured(encoded, url == null ? "" : url);
            String source = doc.optString("source"), key = ReaderDocument.postKey(source);
            boolean linked = bookmark.optBoolean("linked"), loose = redirects(bookmark);
            int status = Math.max(found.optInt("httpStatus"), importHttpStatus);
            // A linked page that never replaced the one before it can't be told from that page, so it isn't captured.
            if (!doc.has("error") && (loose ? opened && !(linked && ReaderDocument.xHost(Uri.parse(source).getHost())) : Objects.equals(key, ReaderDocument.postKey(bookmark.optString("url"))))) {
                // Two links can lead to one post, such as a shared t.co link and the post's own.
                if (importKnown.contains(key) || saving.contains(key)) {
                    // A shared link to a post already stored, such as a t.co link, leaves the queue. One whose post is still
                    // saving stays, in case that save never finishes.
                    if (bookmark.optBoolean("shared") && importStored.contains(key)) unqueue(Collections.singletonList(bookmark.optString("url")));
                    if (linked && ReaderDocument.article(source)) importResolved.put(bookmark.optString("url"), key);
                    if (linked && bookmark.has("post") && ReaderDocument.article(source)) {
                        try { bookmark.put("article", key); } catch (Exception ignored) { }
                        standIn(Collections.singletonList(key), bookmark.optString("post"));
                    }
                    importAt++; importNext(); return;
                }
                importKnown.add(key);
                if (linked && ReaderDocument.article(source)) importResolved.put(bookmark.optString("url"), key);
                if (linked) {
                    try {
                        doc.put("linkedFrom", bookmark.optString("url"));
                        if (bookmark.has("post") && ReaderDocument.article(source)) ReaderDocument.addFromPost(doc, bookmark.optString("post"));
                    } catch (org.json.JSONException ignored) { }
                }
                // The pages a post links to load right after it, and those that are Substack or blog posts save in a short one's place.
                String author = bookmark.optString("author");
                if (author.isEmpty()) author = doc.optString("title").replaceFirst("^@(\\S+).*", "$1");
                List<JSONObject> pages = linked ? new ArrayList<>() : linkedItems(doc, author, importKnown, source);
                boolean links = !linked && !ReaderDocument.linkedPages(doc).isEmpty();
                if (links) {
                    try { bookmark.put("found", ReaderDocument.givesWay(doc) && ReaderDocument.linkedPages(doc).size() > pages.size()); } catch (Exception ignored) { }
                }
                boolean shared = bookmark.optBoolean("shared");
                importWriting++;
                int run = importRun;
                save(doc, CapturePage.imageCookies(doc.optJSONArray("blocks"), source), userAgent, null, null, generation, stored -> {
                    if (stored != null && links) {
                        try { bookmark.put("file", stored.getName()); } catch (Exception ignored) { }
                    }
                    if (stored != null && shared) {
                        // A post with links leaves the queue once it's known whether an article replaces it.
                        if (!links) unqueue(Collections.singletonList(bookmark.optString("url")));
                        else try { bookmark.put("stored", true); } catch (Exception ignored) { }
                    }
                    if (stored != null) importStored.add(key);
                    if (run != importRun) return;
                    importWriting--;
                    if (stored != null && linked) {
                        importedLinked++;
                        if (ReaderDocument.article(source)) {
                            if (bookmark.has("post")) try { bookmark.put("article", key); } catch (Exception ignored) { }
                            if (importArticle == null) importArticle = stored;
                        }
                    } else if (stored != null) imported++;
                    else {
                        try { bookmark.put("retry", true); } catch (Exception ignored) { }
                        addFailure(bookmark, linked ? "Couldn't save the linked post. Check available storage." : "Couldn't save this post. Check available storage.");
                    }
                    if (importWriting == 0 && importEnding && !isDestroyed()) finishImport();
                }, shared && links ? bookmark.optString("url") : null);
                importing.addAll(importAt + 1, pages);
                importAt++;
                importNext();
            } else if (loose && status >= 400) {
                // Before the timeout below, since a t.co link that errors never opens a page of its own.
                String reason = (linked ? "Linked page" : "Page") + " returned error " + status + ".";
                if (CaptureJob.busySite(status)) skipUnloaded(reason); else skipBookmark(reason);
            } else if (loose && !opened) {
                skipUnloaded((linked ? "Linked page" : "Page") + " timed out. Check your connection.");
            } else if (linked) {
                // Most links lead to pages that aren't Substack or blog posts, so passing one over isn't worth a note.
                importAt++;
                importNext();
            } else if (loose) {
                skipBookmark(doc.optString("error", "Xave couldn't read this page."));
            } else {
                // X shows its own error page, without test IDs, when its data doesn't load, so a lost connection can look like a missing post.
                if (!opened) { skipUnloaded("X opened a different page instead of this post."); return; }
                if (CaptureJob.busySite(status)) { skipUnloaded("X returned error " + status + "."); return; }
                skipBookmark(found.optBoolean("article") ? "The Article's text didn't load."
                    : !found.optBoolean("linked") ? "X didn't show this post. It may be deleted or private."
                    : "Xave couldn't read this post.");
            }
        });
    }

    /**
     * Ends a post's links by opening the first article among them in place of a post that gives way to it, which then
     * leaves the library, or else the post, once its images are stored.
     */
    private void land() {
        importLanding = true;
        ui.removeCallbacks(poll);
        // A capture still running on the page would otherwise save and open the next link once it returns.
        importLoads++;
        if (browser != null) browser.stopLoading();
        Map<String, String> links = ReaderDocument.linkedPages(following);
        // In the post's order, so the first article it links to opens. One a link led to through a redirect, which the
        // library had before, answers only to the key it resolved to.
        List<String> articles = new ArrayList<>();
        for (String link : links.keySet()) {
            if (importResolved.containsKey(link)) articles.add(importResolved.get(link));
            articles.add(ReaderDocument.postKey(link));
        }
        File article = importArticle, postFile = importPost;
        if (article == null && articles.isEmpty() && postFile == null) { showLibrary(); error("Couldn't save this capture. Check available storage."); return; }
        String failure = importFailed.isEmpty() ? "" : importFailed.get(0).optString("reason");
        status.setText("Opening…");
        tip.setText("");
        int token = generation;
        boolean light = !dark;
        JSONObject post = following;
        // Every save's text is stored by now, so the reader opens while their images still download, after waiting up to
        // READER_WAIT_MS for them as a single save does.
        io.execute(() -> {
            boolean stays = postFile != null && !ReaderDocument.givesWay(post);
            File found = stays ? postFile : null;
            for (int i = 0; found == null && i < articles.size(); i++) {
                File saved = findSaved(articles.get(i), true);
                try { if (saved != null && ReaderDocument.article(DocumentFiles.summary(saved).optString("source"))) found = saved; } catch (Exception ignored) { }
            }
            if (found == null) found = article;
            File target = found != null ? found : postFile;
            if (target == null) {
                runOnUiThread(() -> { if (token == generation && !isFinishing()) { showLibrary(); error("Couldn't save this capture. Check available storage."); } });
                return;
            }
            if (postFile != null && target != postFile) dropReplaced(postFile, null, articles);
            long until = SystemClock.uptimeMillis() + READER_WAIT_MS;
            while (savingImages.contains(target.getName()) && SystemClock.uptimeMillis() < until) {
                try { Thread.sleep(100); } catch (InterruptedException e) { break; }
            }
            // A toast shows two lines, so it names the first page that didn't save.
            String note = failure;
            boolean pending = savingImages.contains(target.getName());
            JSONObject doc;
            try { doc = readSavedDocument(target); } catch (Exception e) { doc = null; }
            JSONObject saved = doc;
            Map<String, ReaderDocument.Picture> pictures = doc == null ? null : pictures(doc, target, light, resumes(target));
            runOnUiThread(() -> {
                if (token != generation || isFinishing()) return;
                if (saved == null) { showLibrary(); return; }
                showReader(saved, target, pictures, true, pending, null);
                if (!note.isEmpty()) Toast.makeText(this, note, Toast.LENGTH_LONG).show();
            });
        });
    }

    private void skipBookmark(String reason) {
        addFailure(importing.get(importAt), reason);
        importAt++;
        importNext();
    }

    /** Skips a page that didn't load, which a shared link tries again the next time you open Xave. */
    private void skipUnloaded(String reason) {
        try { importing.get(importAt).put("retry", true); } catch (Exception ignored) { }
        skipBookmark(reason);
    }

    private void addFailure(JSONObject bookmark, String reason) {
        try { importFailed.add(new JSONObject(bookmark.toString()).put("reason", reason)); } catch (Exception ignored) { }
    }

    /** Stop and Back. Shared links not yet saved can wait for the next time you open Xave, or be dropped. */
    private void stopImport() {
        int left = bookmarks(importing.size()) - bookmarks(importAt);
        if (!importShared || importEnding || left == 0) { finishImport(); return; }
        show(new AlertDialog.Builder(this).setTitle("Stop saving shared links?")
            .setMessage(left + (left == 1 ? " link hasn't" : " links haven't") + " saved yet.")
            .setNeutralButton("Keep saving", null)
            // The queue changes now, since saves still finishing can hold up the end of the import.
            .setNegativeButton("Discard", (d,w) -> { importDiscard = true; forgetShared(); finishImport(); })
            .setPositiveButton("Save later", (d,w) -> finishImport()));
    }

    private void forgetShared() {
        List<String> done = ShareQueue.finishedPosts(importing, importAt, importWriting > 0, importDiscard);
        for (JSONObject item : importFailed) {
            if (!item.optBoolean("linked") && (importDiscard || !item.optBoolean("retry"))) done.add(item.optString("url"));
        }
        // A post that may give way to an article leaves the queue with that decision instead.
        for (JSONObject item : importing) if (item.has("file")) done.remove(item.optString("url"));
        done.removeIf(link -> !importForgotten.add(link));
        unqueue(done);
    }

    /**
     * Has each post this import saved give way to an article among its links once they've been tried, or now when they
     * won't be, and only then lets its shared link leave the queue. Returns how many give way.
     */
    private int dropReplacedPosts() {
        int replaced = 0;
        for (int i = 0; i < importing.size();) {
            JSONObject post = importing.get(i++);
            boolean article = post.optBoolean("found");
            List<String> resolved = new ArrayList<>();
            for (; i < importing.size() && importing.get(i).optBoolean("linked"); i++) {
                JSONObject item = importing.get(i);
                article |= item.has("article");
                if (item.has("article")) resolved.add(item.optString("article"));
            }
            // A shared link stopped before its post's links stays queued, and its post waits for them.
            if (!post.has("file") || i > importAt && importShared && !importDiscard) continue;
            dropReplaced(new File(library(), post.optString("file")), post.optBoolean("shared") ? post.optString("url") : null, resolved);
            if (article) replaced++;
        }
        return replaced;
    }

    private void unqueue(List<String> links) {
        ShareQueue queue = new ShareQueue(getFilesDir());
        // Static, so it outlives this screen, since a save's callback can arrive after it closed.
        queueing.execute(() -> { try { queue.remove(links); } catch (Exception ignored) { } });
    }

    /** Ends the import, when it's done or you stop it. Anything that didn't save is listed with the reason. */
    private void finishImport() {
        if (!"import".equals(mode)) return;
        // Stopping a post's links again while they finish saving leaves for the library, and the saves finish in the background.
        if (following != null && (importLanding || importEnding && importWriting > 0)) { showLibrary(); return; }
        // A bookmark counts as saved once its text is stored, which waits behind the image downloads of the ones before it.
        // Stopping again while that finishes leaves at once, and the saves finish in the background.
        if (importWriting > 0 && !importEnding) {
            importEnding = true;
            importLoads++;
            ui.removeCallbacks(poll);
            if (browser != null) browser.stopLoading();
            status.setText("Finishing saves…");
            tip.setText("");
            return;
        }
        if (following != null) { land(); return; }
        int tried = bookmarks(importAt), total = bookmarks(importing.size()), saved = imported, articles = importedLinked;
        int posts = saved - dropReplacedPosts();
        if (importShared) forgetShared();
        List<JSONObject> failed = new ArrayList<>(importFailed);
        String stopped = importAt < importing.size() ? "Stopped after " + tried + " of " + total + ". "
            + (importShared && !importDiscard ? "The rest save next time you open Xave. " : "") : "";
        String alsoSaved = articles == 0 ? "" : "as " + (posts > 0 ? posts + (posts == 1 ? " post and " : " posts and ") : "")
            + articles + (articles == 1 ? " linked article" : " linked articles");
        boolean retrying = false;
        for (JSONObject item : failed) retrying |= importShared && !importDiscard && !item.optBoolean("linked") && item.optBoolean("retry");
        String noun = importShared ? " shared link" : " bookmark";
        if (failed.isEmpty()) {
            showLibrary();
            Toast.makeText(this, "Saved " + saved + (stopped.isEmpty() ? "" : " of " + total) + noun + (saved == 1 && stopped.isEmpty() ? "" : "s")
                + (alsoSaved.isEmpty() ? "" : "\n" + alsoSaved), Toast.LENGTH_LONG).show();
            return;
        }
        layout("imported"); document = null; currentFile = null;
        LinearLayout top = bar();
        top.addView(icon("‹", "Back to library", v -> showLibrary()));
        TextView heading = label("Saved " + saved + " of " + tried, 19);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        top.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        top.addView(pill("Done", true, this::showLibrary));
        divider(screen);
        ScrollView scroll = new ScrollView(this);
        LinearLayout entries = new LinearLayout(this); entries.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(entries); screen.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        String notes = (stopped + (alsoSaved.isEmpty() ? "" : "Saved " + alsoSaved + ". ")
            + (retrying ? "Links that didn't load save next time you open Xave." : "")).trim();
        if (!notes.isEmpty()) {
            TextView note = label(notes, 15); note.setTextColor(muted()); note.setPadding(0, dp(12), 0, 0);
            entries.addView(note);
        }
        section(entries, "Not saved · " + failed.size());
        TextView hint = label("Tap an item to open it and capture it yourself.", 15);
        hint.setTextColor(muted()); hint.setPadding(0, 0, 0, dp(4));
        entries.addView(hint);
        for (JSONObject bookmark : failed) {
            LinearLayout row = new LinearLayout(this); row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(0, dp(12), 0, dp(12));
            TextView item = label(headline(bookmark), 18);
            item.setPadding(0, 0, 0, 0); clamp(item);
            TextView author = label(bookmark.optString("author").isEmpty() ? "Shared link"
                : (bookmark.optBoolean("linked") ? "Linked from @" : "@") + bookmark.optString("author"), 14);
            author.setPadding(0, dp(3), 0, 0); author.setTextColor(muted());
            TextView reason = label(bookmark.optString("reason"), 15);
            reason.setPadding(0, dp(6), 0, 0); reason.setTypeface(Typeface.DEFAULT_BOLD);
            row.addView(item); row.addView(author); row.addView(reason);
            row.setOnClickListener(v -> {
                String url = bookmark.optString("url");
                if (LocalImport.isPdf(url)) openLink(url);
                else openOnline(url, true);
            });
            entries.addView(row);
            divider(entries);
        }
    }

    /**
     * A new folder for one save's downloads, which move into the save only once it accepts them. Not the cache folder,
     * which Android may empty mid-download. Each save gets its own, because a download cancelled at the time limit can
     * still finish writing after its save has ended. The folder keeps the name 0.5 gave it for retries, so clearing it
     * also removes what a retry stopped by Android left there.
     */
    private File staging() { return new File(new File(getFilesDir(), "retry"), UUID.randomUUID().toString()); }

    /** Moves the named files from staging into images. Only what the downloads returned: one cancelled at the time limit can still leave a file in staging. */
    private static void moveIn(List<String> written, File staging, File images) throws IOException {
        for (String name : written) {
            images.mkdirs();
            Files.move(new File(staging, name).toPath(), new File(images, name).toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /** Without this, a crashed or memory-killed page renderer would take the whole app down with it. */
    private boolean renderGone(WebView view) {
        if (view == sourceBrowser) { destroySource(); syncTimers(); return true; }
        if (capturing.remove(view) && view != browser) { view.destroy(); return true; }
        if (view != browser) return true;
        ((android.view.ViewGroup)browser.getParent()).removeView(browser);
        browser.destroy(); browser = null;
        showLibrary();
        error("The page stopped unexpectedly, likely from low memory. Open it again.");
        return true;
    }

    private void destroySource() {
        if (sourceBrowser != null) { sourceBrowser.destroy(); sourceBrowser = null; }
        sourceUrl = null;
    }

    /**
     * Each stored image's pixel size, the address of an animated one's first frame, and, when light is set, the factor
     * that whitens its off-white paper, plus the address of each stored GIF clip. It decodes image files the first time,
     * so it runs off the UI thread. resumes draws the first frames now instead of when the page asks for them: the page
     * goes to its place once it has every image, and would show its top until then.
     */
    private Map<String, ReaderDocument.Picture> pictures(JSONObject doc, File file, boolean light, boolean resumes) {
        Map<String, ReaderDocument.Picture> pictures = new HashMap<>();
        File images = DocumentFiles.images(file);
        ImageSizes sizes = new ImageSizes(new File(new File(getCacheDir(), "sizes"), file.getName()));
        Stills stills = stills();
        JSONArray blocks = doc.optJSONArray("blocks");
        for (int i = 0; blocks != null && i < blocks.length(); ++i) {
            JSONObject block = blocks.optJSONObject(i);
            if (block == null) continue;
            String clip = block.optString("clip");
            if (ReaderDocument.clipFile(clip) && new File(images, clip).isFile()) pictures.put(clip, new ReaderDocument.Picture("images/" + clip, 0, 0, 1));
            String name = block.optString("file");
            File image = new File(images, name);
            if (!ReaderDocument.imageFile(name) || !image.isFile()) continue;
            ImageSizes.Size size = sizes.get(image, light);
            if (size == null) sizes.put(image, size = measure(image.getPath(), light));
            // BitmapFactory reads no SVG, and AVIF only on newer Android, so those keep the size the page gave them.
            boolean measured = size.width > 0 && size.height > 0;
            boolean animated = (name.endsWith(".gif") || name.endsWith(".webp")) && (stills.has(image) || animated(image));
            if (animated && resumes) try { stills.open(image).close(); } catch (IOException ignored) { }
            pictures.put(name, new ReaderDocument.Picture("images/" + name, measured ? size.width : block.optInt("width"),
                measured ? size.height : block.optInt("height"), Math.max(1, size.lift), animated ? "images/" + name + "?still" : null));
        }
        sizes.save();
        return pictures;
    }

    private static ImageSizes.Size measure(String path, boolean light) {
        BitmapFactory.Options size = new BitmapFactory.Options();
        size.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(path, size);
        float lift = light ? 1 : 0;
        // Even a downsampled decode can hold the full image in memory, so very large ones keep their paper.
        if (light && size.outWidth > 0 && size.outHeight > 0 && (long) size.outWidth * size.outHeight <= 8_000_000) {
            BitmapFactory.Options sample = new BitmapFactory.Options();
            sample.inSampleSize = Integer.highestOneBit(Math.max(1, Math.max(size.outWidth, size.outHeight) / 200));
            Bitmap small = null;
            // The lift is optional, so running out of memory here leaves the image as it is instead of closing Xave.
            try {
                small = BitmapFactory.decodeFile(path, sample);
                if (small != null) {
                    int[] pixels = new int[small.getWidth() * small.getHeight()];
                    small.getPixels(pixels, 0, small.getWidth(), 0, 0, small.getWidth(), small.getHeight());
                    lift = ImagePaper.lift(pixels, small.getWidth(), small.getHeight());
                }
            } catch (OutOfMemoryError ignored) {
            } finally {
                if (small != null) small.recycle();
            }
        }
        return new ImageSizes.Size(size.outWidth, size.outHeight, lift);
    }

    private Stills stills() { return new Stills(new File(getCacheDir(), "stills"), MainActivity::firstFrame); }

    private static boolean animated(File image) {
        try (InputStream in = new BufferedInputStream(new FileInputStream(image))) { return ReaderDocument.animated(in); }
        catch (IOException e) { return false; }
    }

    /** An animated image's first frame as a PNG, at most about 1200 pixels wide, or null when it can't be decoded. */
    private static byte[] firstFrame(File image) {
        Bitmap frame = null;
        // Without a frame the image shows as saved, moving, so a decode failure costs stillness, not the image.
        try {
            BitmapFactory.Options sample = new BitmapFactory.Options();
            sample.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(image.getPath(), sample);
            sample.inJustDecodeBounds = false;
            sample.inSampleSize = Integer.highestOneBit(Math.max(1, sample.outWidth / 1200));
            frame = BitmapFactory.decodeFile(image.getPath(), sample);
            if (frame == null) return null;
            ByteArrayOutputStream png = new ByteArrayOutputStream();
            return frame.compress(Bitmap.CompressFormat.PNG, 100, png) ? png.toByteArray() : null;
        } catch (OutOfMemoryError e) {
            return null;
        } finally {
            if (frame != null) frame.recycle();
        }
    }

    /** The stored image or GIF clip a reader address names, or null for any other address. */
    private static String storedFile(Uri link) {
        String name = link.getLastPathSegment();
        return "offline.xave.invalid".equals(link.getHost()) && ("/images/" + name).equals(link.getPath())
            && (ReaderDocument.imageFile(name) || ReaderDocument.clipFile(name)) ? name : null;
    }

    private void followLink(String link) {
        if (busy) return;
        String key = ReaderDocument.postKey(ReaderDocument.loadable(link));
        if (key == null || key.equals(ReaderDocument.postKey(document.optString("source")))) {
            askToOpen(link);
            return;
        }
        int token = generation;
        busy = true;
        io.execute(() -> {
            File saved = findSaved(key, true);
            runOnUiThread(() -> {
                if (token != generation || isFinishing()) return;
                if (saved == null || saved.equals(currentFile)) { busy = false; askToOpen(link); return; }
                load(saved, null, this::rememberVisit, false);
            });
        });
    }

    private void rememberVisit() {
        Bundle visit = new Bundle();
        visit.putString("file", currentFile.getName());
        visit.putInt("offset", browser.getScrollY());
        visit.putInt("width", browser.getWidth());
        visit.putInt("zoom", zoom);
        trail.add(visit);
    }

    private void askToOpen(String link) {
        // Links to X open in the capture screen. Other https links can save there too, as a shared link does, when
        // they lead to a Substack or blog post, or go to the device's browser.
        boolean x = link.startsWith("https://") && ReaderDocument.xHost(Uri.parse(link).getHost());
        AlertDialog.Builder ask = new AlertDialog.Builder(MainActivity.this).setNegativeButton("Cancel", null);
        if (x) ask.setMessage("Open this link online?\n" + link).setPositiveButton("Open", (d,w) -> openOnline(link, true));
        else if (ReaderDocument.capturable(link)) ask.setMessage("Save this page in Xave, or open it in your browser?\n" + link)
            .setNeutralButton("Open in browser", (d,w) -> openInBrowser(link)).setPositiveButton("Save", (d,w) -> openLink(link));
        else ask.setMessage("Open this link in your browser?\n" + link).setPositiveButton("Open", (d,w) -> openInBrowser(link));
        show(ask);
    }

    private void returnToArticle() {
        if (busy || trail.isEmpty()) return;
        busy = true;
        Bundle visit = trail.get(trail.size() - 1);
        load(new File(library(), visit.getString("file")), null, () -> {
            trail.remove(trail.size() - 1);
            if (zoom == visit.getInt("zoom") && browser.getWidth() == visit.getInt("width"))
                returnY = visit.getInt("offset");
        }, true);
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        boolean volume = code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN;
        if ("reader".equals(mode) && browser != null && imageViewer == null
                && (code == KeyEvent.KEYCODE_PAGE_UP || code == KeyEvent.KEYCODE_PAGE_DOWN
                    || volume && getPreferences(0).getBoolean("volumePages", false))) {
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                if (foundOpen && foundFrom < 0) foundFrom = browser.getScrollY();
                int step = Math.max(1, browser.getHeight() - dp(36));
                boolean forward = code == KeyEvent.KEYCODE_VOLUME_DOWN || code == KeyEvent.KEYCODE_PAGE_DOWN;
                browser.scrollBy(0, forward ? step : -step);
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    /** pending, when doc was read while its images were still downloading. find is a search to show the matches of, or null. */
    private void showReader(JSONObject doc, File file, Map<String, ReaderDocument.Picture> pictures, boolean captured, boolean pending, String find) {
        showReader(doc, file, pictures, captured, pending, find, null);
    }

    /** marked is where the article's highlights are, or null to look them up after it shows. */
    private void showReader(JSONObject doc, File file, Map<String, ReaderDocument.Picture> pictures, boolean captured, boolean pending, String find,
            Marked marked) {
        JSONObject mark = pendingHighlight;
        pendingHighlight = null;
        findSteps = 0;
        if (mark != null) {
            String text = Passages.text(doc);
            boolean figure = "figure".equals(mark.optString("kind"));
            int at = figure ? Math.min(mark.optInt("at", -1), text.length()) : Highlights.resolve(text, mark);
            boolean flip = getPreferences(0).getBoolean("flipPages", false);
            if (at < 0) Toast.makeText(this, "Couldn't find this highlight in the article.", Toast.LENGTH_LONG).show();
            else if (flip) paperOffset = at;
            else if (!figure) {
                find = Highlights.findable(text.substring(at, Highlights.end(text, at, mark)));
                findSteps = Highlights.findSteps(doc, text, at, null, find);
            }
            else if (!mark.optString("quote").isEmpty()) {
                find = Highlights.findable(mark.optString("quote"));
                findSteps = Highlights.findSteps(doc, text, at, mark.optString("file"), find);
            }
            else if (!text.isEmpty()) getPreferences(0).edit().putFloat("position:" + file.getName(), (float)at / text.length()).apply();
        }
        readerRestoreY = returnY; returnY = -1; pendingFind = find;
        foundOpen = false; foundFrom = -1;
        // Back returns to a loaded page only from the capture just made, not from a saved item opened afterwards.
        if (!captured) destroySource();
        if (captured && "online".equals(mode) && browser != null) {
            destroySource();
            // A page that navigated while images downloaded no longer shows this capture's post.
            if (Objects.equals(ReaderDocument.postKey(doc.optString("source")), ReaderDocument.postKey(browser.getUrl()))) {
                sourceBrowser = browser; sourceUrl = doc.optString("source");
                ((android.view.ViewGroup)browser.getParent()).removeView(browser);
                sourceBrowser.onPause(); browser = null;
            }
        }
        layout("reader"); document = doc; documentPictures = pictures; currentFile = file;
        documentMarks = marked != null ? marked.text : Collections.emptyList();
        documentFigures = marked != null ? marked.figures : Collections.emptySet();
        if (doc.has("change")) getPreferences(0).edit().remove("updated:" + file.getName()).apply();
        documentSaving = pending;
        LinearLayout top = bar();
        boolean nested = !trail.isEmpty();
        boolean notes = fromNotes;
        top.addView(icon("‹", nested ? "Back to article" : notes ? "Back to notes" : "Back to library", v -> {
            if (nested) returnToArticle(); else if (notes) showNoteGroup(noteGroup); else showLibrary();
        }));
        // Back returns to the loaded page, which a single post saved on load may need for the rest of its thread.
        readerHint = sourceBrowser == null ? "" : ReaderDocument.postCount(doc) == 1
            ? "Part of a thread? Press Back to load more." : "Missing something? Press Back to capture again.";
        // The save confirmation sits in the bar, clear of the text. It goes on the first scroll, or after 3 seconds without a
        // hint once the images are saved.
        TextView saved = label("", 14);
        readerNote = saved;
        saved.setTextColor(muted()); saved.setMaxLines(2); saved.setEllipsize(TextUtils.TruncateAt.END);
        top.addView(saved, new LinearLayout.LayoutParams(0, -2, 1));
        if (captured) noteSaved(documentSaving ? ReaderDocument.savingMessage(doc, 0, 0) : ReaderDocument.savedMessage(doc), !documentSaving);
        top.addView(icon("⋮", "More options", this::readerOptions));
        divider(screen);
        browser = new WebView(this) {
            @Override public android.view.ActionMode startActionMode(android.view.ActionMode.Callback callback, int type) {
                android.view.ActionMode menu = super.startActionMode(new HighlightMenu(callback, MainActivity.this), type);
                if (unselect && menu != null) { unselect = false; post(menu::finish); }
                return menu;
            }
        };
        syncTimers();
        browser.setBackgroundColor(bg());
        WebSettings s = browser.getSettings();
        s.setJavaScriptEnabled(false); s.setAllowFileAccess(false); s.setAllowContentAccess(false);
        s.setBlockNetworkLoads(true); s.setTextZoom(zoom);
        File images = DocumentFiles.images(file);
        browser.setWebViewClient(new WebViewClient() {
            // Network loads stay blocked; the article's own images and GIF clips are served from app storage.
            @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                String name = storedFile(request.getUrl());
                if (name == null) return null;
                if ("still".equals(request.getUrl().getQuery())) return new WebResourceResponse("image/png", null, stills().openWhenRead(new File(images, name)));
                try { return new WebResourceResponse(ReaderDocument.fileType(name), null, new FileInputStream(new File(images, name))); }
                catch (Exception e) { return null; }
            }
            @Override public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                return renderGone(view);
            }
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String image = storedFile(request.getUrl());
                if (image != null) {
                    if (ReaderDocument.imageFile(image) && documentPictures.containsKey(image)) showImage(images, image, documentPictures.get(image).lift);
                    return true;
                }
                String link = request.getUrl().toString();
                if (!ReaderDocument.webUrl(link)) return true;
                followLink(link);
                return true;
            }
            @Override public void onPageCommitVisible(WebView view, String url) {
                if (view != browser || earlierLoad(url)) return;
                documentShown = documentLoads;
                if (reloadOnceShown) { reloadOnceShown = false; loadDocument(); return; }
                int load = documentLoads;
                view.postVisualStateCallback(0, new WebView.VisualStateCallback() {
                    @Override public void onComplete(long requestId) { returnOnceTallEnough(view, load, 40); }
                });
            }
            @Override public void onPageFinished(WebView view, String url) {
                // WebView also calls this for a load that a newer one cancelled, and can then name the earlier address for the newer.
                if (view != browser || earlierLoad(url) && documentShown != documentLoads) return;
                int load = documentLoads;
                view.postVisualStateCallback(0, new WebView.VisualStateCallback() {
                    int waits;
                    @Override public void onComplete(long requestId) {
                        if (view != browser || load != documentLoads) return;
                        // Right after Xave is installed or updated, the page can be drawn before it has a height, and
                        // scrolling then lands at the top, which would be saved as where you are.
                        if (view.getContentHeight() == 0 && waits++ < 40) { view.postDelayed(() -> onComplete(requestId), 50); return; }
                        int restoreY = readerRestoreY;
                        readerRestoreY = -1;
                        String find = pendingFind;
                        pendingFind = null;
                        if (restoreY >= 0 && !positioned) {
                            view.scrollTo(0, restoreY);
                            positioned = !foundOpen;
                            updateReadingProgress();
                            return;
                        }
                        // Opened from a search, so it goes to the first match instead of where you left off.
                        if (find != null) {
                            foundOpen = true; positioned = false;
                            startFind(find);
                            return;
                        }
                        if (!positioned && view.getScrollY() == 0) restoreScroll(file);
                        positioned = true;
                        updateReadingProgress();
                    }
                });
            }
        });
        browser.setOnScrollChangeListener((view,x,y,oldX,oldY) -> {
            if (y != oldY) saved.setText("");
            if (y > 0 && !positioned && !foundOpen && pendingFind == null && documentShown == documentLoads) { readerRestoreY = -1; positioned = true; }
            if (foundOpen && foundFrom >= 0 && Math.abs(y - foundFrom) > dp(8)) { foundOpen = false; positioned = true; }
            updateReadingProgress();
        });
        browser.setOnTouchListener((view, event) -> {
            if (foundOpen && foundFrom < 0 && event.getActionMasked() == MotionEvent.ACTION_DOWN) foundFrom = view.getScrollY();
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN && browser.getContentHeight() > 0)
                touchedAt = (view.getScrollY() + event.getY()) / (browser.getContentHeight() * browser.getScale());
            return false;
        });
        // A page turn key or a mouse wheel scrolls the reader without touching it.
        browser.setOnKeyListener((view, code, event) -> {
            if (foundOpen && foundFrom < 0 && event.getAction() == KeyEvent.ACTION_DOWN) foundFrom = view.getScrollY();
            return false;
        });
        browser.setOnGenericMotionListener((view, event) -> {
            if (foundOpen && foundFrom < 0 && event.getActionMasked() == MotionEvent.ACTION_SCROLL) foundFrom = view.getScrollY();
            return false;
        });
        screen.addView(browser, new LinearLayout.LayoutParams(-1, 0, 1));
        divider(screen);
        LinearLayout footer = bar(); footer.setPadding(0, dp(8), 0, dp(8));
        finding = null;
        findPrev = pill("Previous", false, () -> { foundFrom = -1; browser.findNext(false); });
        findPrev.setContentDescription("Previous match");
        findPrev.setVisibility(View.GONE);
        footer.addView(findPrev);
        readingProgress = label("0%", 16); readingProgress.setTypeface(Typeface.DEFAULT_BOLD);
        readingProgress.setGravity(Gravity.CENTER);
        readingProgress.setOnClickListener(v -> { if (finding != null) clearFind(); });
        footer.addView(readingProgress, new LinearLayout.LayoutParams(0, -2, 1));
        findNext = pill("Next", false, () -> { foundFrom = -1; browser.findNext(true); });
        findNext.setContentDescription("Next match");
        findNext.setVisibility(View.GONE);
        footer.addView(findNext);
        // In the footer, not a bar of its own, so showing it doesn't resize the page, which redraws an e-ink screen.
        highlightBar = new LinearLayout(this);
        highlightBar.setGravity(Gravity.CENTER_VERTICAL);
        highlightBar.setVisibility(View.GONE);
        footer.addView(highlightBar, new LinearLayout.LayoutParams(0, -2, 1));
        documentShown = documentLoads; reloadOnceShown = false;
        loadDocument();
        // The images finished between reading the save and showing it, so nothing else will show them.
        if (documentSaving && !savingImages.contains(file.getName())) showSavedImages(file, null);
        if (openPaper || find == null && getPreferences(0).getBoolean("flipPages", false)) pages();
        openPaper = false;
        if (marked == null) refreshMarks();
    }

    private void pages() {
        if (paper != null || currentFile == null) return;
        String text = Passages.text(document);
        if (text.isEmpty()) { paperOffset = -1; return; }
        if (paperOffset < 0) rememberPosition();
        File file = currentFile;
        float ratio = getPreferences(0).getFloat("position:" + file.getName(), 0);
        int at = paperOffset >= 0 ? paperOffset : Math.round(text.length() * ratio);
        if (paperOffset >= 0)
            getPreferences(0).edit().putFloat("position:" + file.getName(), Math.min(1f, (float)at / text.length())).apply();
        paperOffset = -1;
        paper = new PaperReader(this, file, text, at, dark, zoom);
        paper.mark(documentMarks);
        PaperReader shown = paper;
        paper.setOnCancelListener(d -> {
            if (paper == shown && getPreferences(0).getBoolean("flipPages", false)) onBackPressed();
        });
        paper.setOnDismissListener(d -> {
            if (paper != shown) return;
            paper = null;
            restoreScroll(file);
            positioned = documentShown == documentLoads && !foundOpen;
        });
        paper.show();
    }

    private boolean resumes(File file) { return getPreferences(0).getFloat("position:" + file.getName(), 0) > 0; }

    private void restoreScroll(File file) {
        if (!reading(file) || browser == null) return;
        float position = getPreferences(0).getFloat("position:" + file.getName(), 0);
        float range = browser.getContentHeight() * browser.getScale() - browser.getHeight();
        browser.scrollTo(0, Math.round(position * Math.max(0, range)));
        // Keep the exact text offset until the reader scrolls, even when it rounds to a different pixel.
        restoredScroll = position > 0 ? browser.getScrollY() : -1;
    }

    private void returnOnceTallEnough(WebView view, int load, int waits) {
        if (view != browser || load != documentLoads || readerRestoreY < 0 || positioned || foundOpen) return;
        if (view.getContentHeight() * view.getScale() - view.getHeight() < readerRestoreY && waits > 0) {
            view.postDelayed(() -> returnOnceTallEnough(view, load, waits - 1), 50);
            return;
        }
        view.scrollTo(0, readerRestoreY);
        readerRestoreY = -1;
        positioned = true;
        updateReadingProgress();
    }

    private boolean earlierLoad(String url) { return url.startsWith(DOCUMENT) && !url.equals(DOCUMENT + documentLoads); }

    private void loadDocument() {
        if (documentShown != documentLoads) { reloadOnceShown = true; return; }
        // Right after a capture the reader keeps the loaded page with WebView timers paused, which can hold back
        // onPageFinished. A new save has no position to go back to, so where you scroll counts from the start.
        positioned = sourceBrowser != null && readerRestoreY < 0 && !getPreferences(0).contains("position:" + currentFile.getName());
        documentLoads++;
        touchedAt = -1;
        browser.loadDataWithBaseURL(DOCUMENT + documentLoads, ReaderDocument.html(document, dark, documentSaving, documentPictures::get, documentMarks, documentFigures), "text/html", "UTF-8", null);
    }

    /** Puts message in the reader bar, with the hint after it. fades clears it after 3 seconds when there is no hint. */
    private void noteSaved(String message, boolean fades) {
        TextView note = readerNote;
        note.setText(message + (readerHint.isEmpty() ? "" : "\n" + readerHint));
        if (fades && readerHint.isEmpty()) note.postDelayed(() -> { if (note == readerNote) note.setText(""); }, 3000);
    }

    /** Whether the reader shows file, or Back in it returns there. */
    static boolean hasOpenReader(File file) {
        MainActivity screen = onScreen.get();
        if (screen == null) return false;
        if (screen.reading(file)) return true;
        if (screen.isDestroyed() || !"reader".equals(screen.mode)) return false;
        for (Bundle visit : new ArrayList<>(screen.trail)) if (file.getName().equals(visit.getString("file"))) return true;
        return false;
    }

    private boolean reading(File file) {
        return !isDestroyed() && "reader".equals(mode) && file.equals(currentFile);
    }

    /** Counts a new save's image downloads in the reader bar while the reader shows it. */
    private void showSavingProgress(File file, int finished, int count) {
        if (documentSaving && reading(file)) noteSaved(ReaderDocument.savingMessage(document, finished, count), false);
    }

    /**
     * Swaps the placeholders of a save that opened before its images downloaded for what downloaded, at the same reading
     * position. finished is the save with its images, or null to read it from storage.
     */
    private void showSavedImages(File file, JSONObject finished) {
        if (!documentSaving || !reading(file)) return;
        boolean light = !dark;
        // Measuring the images decodes them, so it runs on io, as opening a save does.
        io.execute(() -> {
            JSONObject doc;
            try { doc = finished != null ? finished : readSavedDocument(file); } catch (Exception e) { return; }
            Map<String, ReaderDocument.Picture> pictures = pictures(doc, file, light, true);
            runOnUiThread(() -> {
                if (!documentSaving || !reading(file)) return;
                documentSaving = false;
                rememberPosition();
                document = doc; documentPictures = pictures;
                String again = finding;
                if (finding != null) clearFind();
                noteSaved(ReaderDocument.savedMessage(doc), true);
                // Placeholders hold each image's size, so the same offset keeps your place where a share of the length wouldn't.
                // Only an image above it whose size the page didn't report can still move the text. A reader not yet at
                // its saved place keeps going there instead.
                if (positioned) readerRestoreY = browser.getScrollY();
                // Opened at a match and not yet scrolled, so it goes back to the match, and the reload's jump isn't yours.
                if (foundOpen) { pendingFind = again; foundFrom = -1; }
                loadDocument();
            });
        });
    }

    /** Shows one stored image on its own screen, where pinching enlarges text too small to read in the article. */
    private void showImage(File images, String name, float lift) {
        Dialog viewer = new Dialog(this, dark ? android.R.style.Theme_Black_NoTitleBar_Fullscreen : android.R.style.Theme_Light_NoTitleBar_Fullscreen);
        imageViewer = viewer;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL); box.setBackgroundColor(bg());
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL); top.setPadding(0, 0, dp(12), 0);
        top.addView(icon("‹", "Back to the article", v -> viewer.dismiss()));
        TextView hint = label("Pinch to zoom", 14); hint.setTextColor(muted());
        top.addView(hint, new LinearLayout.LayoutParams(0, -2, 1));
        if (documentFigures.contains(name)) {
            TextView marked = label("Highlighted", 14); marked.setTextColor(muted());
            top.addView(marked);
        } else top.addView(pill("Highlight", false, () -> { viewer.dismiss(); highlightFigure(images, name); }));
        box.addView(top);
        WebView view = new WebView(this);
        view.setBackgroundColor(bg());
        WebSettings s = view.getSettings();
        s.setJavaScriptEnabled(false); s.setAllowFileAccess(false); s.setAllowContentAccess(false);
        s.setBlockNetworkLoads(true); s.setBuiltInZoomControls(true); s.setDisplayZoomControls(false);
        view.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest request) {
                if (!name.equals(storedFile(request.getUrl()))) return null;
                try { return new WebResourceResponse(ReaderDocument.fileType(name), null, new FileInputStream(new File(images, name))); }
                catch (Exception e) { return null; }
            }
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest request) { return true; }
            @Override public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail detail) {
                viewer.dismiss();
                return true;
            }
        });
        box.addView(view, new LinearLayout.LayoutParams(-1, 0, 1));
        viewer.setContentView(box);
        viewer.setOnDismissListener(d -> {
            box.removeView(view); view.destroy();
            if (imageViewer == viewer) imageViewer = null;
        });
        // min-height lets an image taller than the screen grow the page instead of centering its top out of reach.
        view.loadDataWithBaseURL("https://offline.xave.invalid/", "<!doctype html><meta name='viewport' content='width=device-width,initial-scale=1,maximum-scale=5'>"
            + "<style>html{height:100%}body{margin:0;min-height:100%;display:flex;align-items:center}img{width:100%;height:auto" + (name.endsWith(".svg") ? ";background:#fff" : "") + "}</style>"
            + "<img src=\"images/" + name + "\"" + (lift > 1 ? " style=\"filter:brightness(" + String.format(java.util.Locale.ROOT, "%.3f", lift) + ")\"" : "") + ">",
            "text/html", "UTF-8", null);
        viewer.show();
    }

    /**
     * Timers are global to every WebView. They stay paused while the reader shows a fresh capture, so its
     * loaded X page, kept for Back, runs no scripts behind it.
     */
    private void syncTimers() {
        if (browser == null) return;
        if (foreground && sourceBrowser == null) browser.resumeTimers(); else browser.pauseTimers();
    }

    private void openInBrowser(String link) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(link))); }
        catch (android.content.ActivityNotFoundException e) { error("No browser is installed."); }
    }

    private void updateReadingProgress() {
        if (!"reader".equals(mode) || browser == null || readingProgress == null || finding != null) return;
        float range = browser.getContentHeight() * browser.getScale() - browser.getHeight();
        int percent = browser.getContentHeight() == 0 ? 0 : range <= dp(2) ? 100 : Math.max(0, Math.min(100, Math.round(browser.getScrollY() * 100 / range)));
        readingProgress.setText(percent + "%");
    }

    void readerOptions(View anchor) {
        List<String> items = new ArrayList<>(Arrays.asList("Find", "Share link", "Export", "Open original", "Settings", "Delete"));
        String source = document.optString("source"), feed = document.optString("feed");
        if (!ReaderDocument.webUrl(source)) { items.remove("Open original"); items.remove("Share link"); }
        if (ReaderDocument.capturable(source) && !LocalImport.isPdf(source))
            items.add(1, UpdateJob.urls(this, "pages").contains(source) ? "Stop updates" : "Follow updates");
        if (ReaderDocument.capturable(feed)) items.add(1, UpdateJob.urls(this, "feeds").contains(feed) ? "Unfollow feed" : "Follow feed");
        if (!documentMarks.isEmpty() || !documentFigures.isEmpty()) items.add(1, "Highlights");
        if (document.has("change")) items.add(0, "What changed");
        if (!documentSaving && ImageDownloads.retryable(document, documentPictures::containsKey) > 0) items.add(items.size() - 1, "Retry missing images");
        popup(anchor, items.toArray(new String[0]), which -> {
            String item = items.get(which);
            if ("Find".equals(item)) find();
            else if ("Highlights".equals(item)) articleNotes();
            else if ("Settings".equals(item)) settings();
            else if ("Follow updates".equals(item) || "Stop updates".equals(item)) UpdateJob.follow(this, "pages", source);
            else if ("Follow feed".equals(item) || "Unfollow feed".equals(item))
                new AlertDialog.Builder(this).setTitle(item + "?").setMessage(feed).setNegativeButton("Cancel", null)
                    .setPositiveButton(item, (d,w) -> UpdateJob.follow(this, "feeds", feed)).show();
            else if ("What changed".equals(item)) {
                String text = Passages.text(document), old = document.optString("previous");
                int at = Math.max(0, Math.min(text.length(), document.optInt("change")));
                String fresh = text.substring(at, Math.min(at + 500, text.length()));
                new AlertDialog.Builder(this).setTitle(old.isEmpty() ? "New text" : "First edit")
                    .setMessage(old.isEmpty() ? fresh : "Before\n" + old + "\n\nNow\n" + fresh)
                    .setNegativeButton("Close", null).setPositiveButton("Read here", (d,w) -> {
                        if (paper != null) paper.jump(at);
                        else { paperOffset = at; pages(); }
                    }).show();
            }
            else if ("Share link".equals(item)) shareLink();
            else if ("Export".equals(item)) exportDocument();
            else if ("Open original".equals(item)) openOnline(document.optString("source"));
            else if ("Retry missing images".equals(item)) retryImages();
            else deleteCurrent();
        });
    }

    /** Downloads the images a save missed from the links it kept, so the X page doesn't have to load again. */
    private void retryImages() {
        File file = currentFile;
        if (!retrying.add(file.getName())) {
            Toast.makeText(this, "Still downloading images", Toast.LENGTH_SHORT).show();
            return;
        }
        Map<String, String> cookies = CapturePage.imageCookies(document.optJSONArray("blocks"), document.optString("source"));
        String userAgent = browser.getSettings().getUserAgentString();
        Context app = getApplicationContext();
        File images = DocumentFiles.images(file);
        // Downloads wait here and move in only if the save is unchanged, so a backup restored meanwhile keeps its images.
        File staging = staging();
        Toast.makeText(this, "Downloading images…", Toast.LENGTH_SHORT).show();
        // On captures, not io, because io stops when this screen closes and the download must still finish.
        captures.execute(() -> {
            try {
                // Folders earlier downloads left behind, when the app was killed or a late download wrote into one.
                clear(staging.getParentFile());
                // One snapshot of the save, taken where a restore can't be halfway through, decides what to download.
                String read;
                Map<String, Long> stored;
                synchronized (deleting) {
                    read = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
                    stored = storedFiles(images);
                }
                JSONObject doc = new JSONObject(read);
                int missing = ImageDownloads.retryable(doc, stored::containsKey);
                List<String> written = ImageDownloads.save(doc, cookies, userAgent, stored, staging, (done, count) -> { });
                int downloaded = missing - ImageDownloads.retryable(doc, name -> written.contains(name) || stored.containsKey(name));
                synchronized (deleting) {
                    // Deleted, replaced by a new capture, or restored over while its images downloaded, which changes its text
                    // or its image files; writing would undo that.
                    if (!file.exists() || !read.equals(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                            || !stored.equals(storedFiles(images))) return;
                    moveIn(written, staging, images);
                    long saved = file.lastModified();
                    writeAtomic(file, doc.toString());
                    // The library dates and orders items by this time, so finishing a save's images doesn't make it new.
                    file.setLastModified(saved);
                }
                String message = missing == 0 ? "No images left to download"
                    : downloaded == 0 ? "Couldn't download images.\nCheck your connection."
                    : downloaded < missing ? "Downloaded " + downloaded + " of " + missing + " images"
                    : downloaded == 1 ? "Downloaded 1 image" : "Downloaded " + downloaded + " images";
                runOnUiThread(() -> {
                    Toast.makeText(app, message, Toast.LENGTH_LONG).show();
                    MainActivity now = onScreen.get();
                    if (now != null && !now.isDestroyed()) now.showRetried(file, doc);
                });
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(app, "Couldn't save images.\nCheck available storage.", Toast.LENGTH_LONG).show());
            } finally {
                clear(staging);
                retrying.remove(file.getName());
            }
        });
    }

    /** Reloads the open save in place, at the same reading position, when doc has images the reader still shows as missing. */
    private void showRetried(File file, JSONObject doc) {
        boolean light = !dark;
        // Measuring the images decodes them, so it runs on io, as opening a save does. That also queues it behind a reader
        // still opening this save, as after a theme change, so the check below runs once that reader shows.
        io.execute(() -> {
            Map<String, ReaderDocument.Picture> pictures = pictures(doc, file, light, true);
            runOnUiThread(() -> {
                // The saved copy can also have gained images from its first save, which runs before this on captures.
                if (isDestroyed() || !"reader".equals(mode) || !file.equals(currentFile)
                        || ImageDownloads.retryable(doc, pictures::containsKey) >= ImageDownloads.retryable(document, documentPictures::containsKey)) return;
                rememberPosition();
                document = doc; documentPictures = pictures;
                String again = finding;
                if (finding != null) clearFind();
                // Opened at a match and not yet scrolled, so it goes back to the match, and the reload's jump isn't yours.
                if (foundOpen) { pendingFind = again; foundFrom = -1; }
                loadDocument();
            });
        });
    }

    private static Map<String, Long> storedFiles(File images) {
        HashMap<String, Long> files = new HashMap<>();
        File[] list = images.listFiles();
        if (list != null) for (File stored : list) files.put(stored.getName(), stored.length());
        return files;
    }

    private static void clear(File folder) {
        File[] files = folder.listFiles();
        if (files != null) for (File file : files) clear(file);
        folder.delete();
    }

    /** Previous and Next appear to step through the matches until you tap the count, which hides them. */
    private void find() {
        EditText query = new EditText(this);
        query.setSingleLine(true); query.setHint("Text to find");
        if (finding != null) query.setText(finding);
        new AlertDialog.Builder(this).setTitle("Find").setView(query).setNegativeButton("Cancel", null)
            .setPositiveButton("Find", (d,w) -> {
                String words = query.getText().toString().trim();
                if (words.isEmpty() || browser == null) return;
                if (paper != null) paper.dismiss();
                findSteps = 0;
                startFind(words);
            }).show();
    }

    private void startFind(String words) {
        finding = words;
        findPrev.setVisibility(View.VISIBLE);
        findNext.setVisibility(View.VISIBLE);
        browser.setFindListener((active, count, done) -> {
            if (done && findSteps > 0 && active < count - 1) { findSteps--; browser.findNext(true); return; }
            if (done && finding != null) readingProgress.setText(count == 0 ? "No matches · tap to clear" : (active + 1) + " of " + count + " · tap to clear");
        });
        // The jump to the first match isn't your scroll.
        foundFrom = -1;
        browser.findAllAsync(words);
    }

    private void clearFind() {
        finding = null;
        findPrev.setVisibility(View.GONE);
        findNext.setVisibility(View.GONE);
        if (browser != null) browser.clearMatches();
        updateReadingProgress();
    }

    private void shareLink() {
        Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, document.optString("source"));
        startActivity(Intent.createChooser(send, "Share link"));
    }

    private File notes() { File dir = Highlights.dir(getFilesDir()); dir.mkdirs(); return dir; }

    private static final class Marked {
        final List<int[]> text = new ArrayList<>();
        final Set<String> figures = new HashSet<>();
    }

    /** Where doc's highlights fall in its text, and the images of its highlighted figures. Reads files. */
    private static Marked marked(File dir, JSONObject doc, String articleName) {
        Marked marked = new Marked();
        JSONObject group = Highlights.group(dir, doc, articleName);
        JSONArray highlights = group == null ? null : group.optJSONArray("highlights");
        if (highlights == null || highlights.length() == 0) return marked;
        String text = Passages.text(doc);
        for (int i = 0; i < highlights.length(); i++) {
            JSONObject highlight = highlights.optJSONObject(i);
            if (highlight == null) continue;
            if ("figure".equals(highlight.optString("kind"))) { marked.figures.add(highlight.optString("file")); continue; }
            int at = Highlights.resolve(text, highlight);
            if (at >= 0) marked.text.add(new int[]{at, Highlights.end(text, at, highlight)});
        }
        return marked;
    }

    /** Looks up the open article's highlights again and, if they changed, shows them. */
    private void refreshMarks() {
        JSONObject doc = document;
        File file = currentFile, dir = notes();
        if (doc == null || file == null) return;
        io.execute(() -> {
            Marked marked = marked(dir, doc, file.getName());
            runOnUiThread(() -> {
                if (document != doc || !reading(file)) return;
                if (same(marked.text, documentMarks) && marked.figures.equals(documentFigures)) return;
                documentMarks = marked.text; documentFigures = marked.figures;
                if (paper != null) paper.mark(documentMarks);
                boolean light = !dark;
                // Saved reading runs no JavaScript, so a mark appears by loading the page again where it was.
                io.execute(() -> {
                    pictures(doc, file, light, true);
                    runOnUiThread(() -> {
                        if (document != doc || !reading(file) || browser == null) return;
                        rememberPosition();
                        if (finding != null) clearFind();
                        // Before the page reaches its saved place, or behind Flip pages, its scroll isn't where you are, so the
                        // reload goes to the saved place instead.
                        if (paper == null && (positioned || foundOpen)) { readerRestoreY = browser.getScrollY(); foundOpen = false; }
                        loadDocument();
                    });
                });
            });
        });
    }

    private static boolean same(List<int[]> a, List<int[]> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) if (!Arrays.equals(a.get(i), b.get(i))) return false;
        return true;
    }

    /** Saves the passage from start to end of the article's text, selected in Flip pages. */
    void highlightPassage(int start, int end) {
        if (paper == null || document == null) return;
        PaperReader shown = paper;
        JSONObject doc = document;
        File file = currentFile, dir = notes();
        io.execute(() -> {
            try {
                String text = Passages.text(doc);
                JSONObject found = Highlights.anchor(text, text.substring(start, end), (float)start / text.length());
                JSONObject stored = Highlights.group(dir, doc, file.getName());
                JSONObject before = found == null ? null : Highlights.same(stored, found);
                JSONObject mark = before != null ? before : found != null ? found : new JSONObject().put("quote", text.substring(start, end).trim()).put("at", -1);
                String group = before != null ? stored.optString("name") : Highlights.add(dir, doc, file.getName(), mark);
                JSONObject summary = ReaderDocument.summary(doc);
                runOnUiThread(() -> {
                    if (paper != shown) return;
                    if (before != null) shown.notice("Already highlighted", new String[]{"Note", "Share"}, new Runnable[]{
                        () -> editNote(summary, group, mark, null),
                        () -> shareHighlight(summary, group, mark)});
                    else shown.notice("Highlighted", new String[]{"Note", "Share", "Undo"}, new Runnable[]{
                        () -> editNote(summary, group, mark, null),
                        () -> shareHighlight(summary, group, mark),
                        () -> removeHighlight(group, mark, this::refreshMarks)});
                    refreshMarks();
                });
            } catch (Exception e) {
                runOnUiThread(() -> error("Couldn't save the highlight. Check available storage."));
            }
        });
    }

    /** Saves a figure with its own copy of the image, placed where the text after it starts. */
    private void highlightFigure(File images, String name) {
        if (!"reader".equals(mode) || document == null) return;
        JSONObject doc = document;
        File file = currentFile, dir = notes();
        io.execute(() -> {
            try {
                JSONArray blocks = doc.optJSONArray("blocks");
                int[] starts = Passages.starts(doc);
                String caption = "";
                int at = -1, found = -1;
                for (int i = 0; blocks != null && i < blocks.length(); i++) {
                    JSONObject block = blocks.optJSONObject(i);
                    if (found < 0 && block != null && "image".equals(block.optString("kind")) && name.equals(block.optString("file"))) {
                        found = i;
                        caption = "Image".equals(block.optString("text")) ? "" : block.optString("text").trim();
                    }
                    if (found >= 0 && starts[i] >= 0) { at = starts[i]; break; }
                }
                if (found >= 0 && at < 0) at = Passages.text(doc).length();
                JSONObject mark = new JSONObject().put("kind", "figure").put("file", name).put("quote", caption).put("at", at);
                String group = Highlights.addFigure(dir, doc, file.getName(), mark, new File(images, name));
                JSONObject summary = ReaderDocument.summary(doc);
                runOnUiThread(() -> {
                    if (!reading(file)) return;
                    showHighlighted(summary, group, mark, false);
                    refreshMarks();
                });
            } catch (Exception e) {
                runOnUiThread(() -> error("Couldn't save the highlight. Check available storage."));
            }
        });
    }

    /** Saves the reader's selection, placed in the article's text near where you are reading when the words repeat. */
    private void highlight(String selected) {
        if (!"reader".equals(mode) || document == null || selected.trim().isEmpty()) return;
        unselect = true;
        ui.removeCallbacks(keepSelections);
        ui.postDelayed(keepSelections, 2000);
        rememberPosition();
        JSONObject doc = document;
        File file = currentFile, dir = notes();
        float near = touchedAt >= 0 ? touchedAt : getPreferences(0).getFloat("position:" + file.getName(), 0);
        io.execute(() -> {
            try {
                JSONObject found = Highlights.anchor(Passages.text(doc), selected, near);
                JSONObject stored = Highlights.group(dir, doc, file.getName());
                JSONObject before = found == null ? null : Highlights.same(stored, found);
                JSONObject mark = before != null ? before : found != null ? found : new JSONObject().put("quote", selected.trim()).put("at", -1);
                String group = before != null ? stored.optString("name") : Highlights.add(dir, doc, file.getName(), mark);
                JSONObject summary = ReaderDocument.summary(doc);
                runOnUiThread(() -> {
                    if (found == null) Toast.makeText(this, "Saved to Notes, but its place in the article wasn't found.", Toast.LENGTH_LONG).show();
                    if (!reading(file)) return;
                    showHighlighted(summary, group, mark, before != null);
                    refreshMarks();
                });
            } catch (Exception e) {
                runOnUiThread(() -> error("Couldn't save the highlight. Check available storage."));
            }
        });
    }

    /**
     * Note, Share, and Undo for the highlight just made, in place of the reading progress for a few seconds. again means
     * mark was already saved, so there's nothing to undo.
     */
    private void showHighlighted(JSONObject summary, String group, JSONObject mark, boolean again) {
        LinearLayout bar = highlightBar;
        bar.removeAllViews();
        TextView said = label(again ? "Already highlighted" : "Highlighted", 16);
        bar.addView(said, new LinearLayout.LayoutParams(0, -2, 1));
        bar.addView(pill("Note", false, () -> { hideHighlighted(); editNote(summary, group, mark, null); }));
        bar.addView(gap());
        bar.addView(pill("Share", false, () -> { hideHighlighted(); shareHighlight(summary, group, mark); }));
        if (!again) {
            bar.addView(gap());
            bar.addView(pill("Undo", true, () -> { hideHighlighted(); removeHighlight(group, mark, this::refreshMarks); }));
        }
        findPrev.setVisibility(View.GONE); findNext.setVisibility(View.GONE); readingProgress.setVisibility(View.GONE);
        bar.setVisibility(View.VISIBLE);
        ui.removeCallbacks(hideHighlighted);
        ui.postDelayed(hideHighlighted, highlightedTime());
    }

    /**
     * How long Note, Share and Undo stay after a highlight: 6 seconds, inside Material's 4 to 10 for a message with
     * actions, or longer when Android's "Time to take action" setting asks.
     */
    int highlightedTime() {
        if (Build.VERSION.SDK_INT < 29) return 6000;
        return ((android.view.accessibility.AccessibilityManager)getSystemService(ACCESSIBILITY_SERVICE)).getRecommendedTimeoutMillis(6000,
            android.view.accessibility.AccessibilityManager.FLAG_CONTENT_TEXT | android.view.accessibility.AccessibilityManager.FLAG_CONTENT_CONTROLS);
    }

    private void hideHighlighted() {
        ui.removeCallbacks(hideHighlighted);
        if (highlightBar == null || highlightBar.getVisibility() != View.VISIBLE || !"reader".equals(mode)) return;
        highlightBar.setVisibility(View.GONE);
        readingProgress.setVisibility(View.VISIBLE);
        if (finding != null) { findPrev.setVisibility(View.VISIBLE); findNext.setVisibility(View.VISIBLE); }
    }

    private View gap() {
        View gap = new View(this);
        gap.setLayoutParams(new LinearLayout.LayoutParams(dp(8), 1));
        return gap;
    }

    /** done runs once the note is saved, to show it. */
    private void editNote(JSONObject summary, String group, JSONObject mark, Runnable done) {
        EditText field = new EditText(this);
        field.setText(mark.optString("note")); field.setHint("Your note"); field.setMinLines(3); field.setGravity(Gravity.TOP);
        field.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        new AlertDialog.Builder(this).setTitle("Note").setView(field).setNegativeButton("Cancel", null)
            .setNeutralButton("Share", (d,w) -> saveNote(summary, group, mark, field.getText().toString().trim(), true, done))
            .setPositiveButton("Save", (d,w) -> saveNote(summary, group, mark, field.getText().toString().trim(), false, done)).show();
    }

    private void saveNote(JSONObject summary, String group, JSONObject mark, String note, boolean share, Runnable done) {
        File dir = notes();
        String id = mark.optString("id");
        io.execute(() -> {
            try {
                Highlights.setNote(dir, group, id, note);
                runOnUiThread(() -> {
                    try { mark.put("note", note); } catch (Exception ignored) { }
                    if (share) shareHighlight(summary, group, mark);
                    if (done != null) done.run();
                });
            } catch (Exception e) {
                runOnUiThread(() -> error("Couldn't save the note. Check available storage."));
            }
        });
    }

    private void removeHighlight(String group, JSONObject mark, Runnable done) {
        File dir = notes();
        String id = mark.optString("id");
        io.execute(() -> {
            try {
                Highlights.remove(dir, group, id);
                if (done != null) runOnUiThread(done);
            } catch (Exception e) {
                runOnUiThread(() -> error("Couldn't remove the highlight."));
            }
        });
    }

    /**
     * summary gives the title and link the shared text ends with. A figure goes with its image, but not an SVG, whose
     * scripts another app might run.
     */
    private void shareHighlight(JSONObject summary, String group, JSONObject mark) {
        String text = Highlights.shareText(summary, mark);
        File image = Highlights.image(notes(), group, mark);
        if (image == null || image.getName().endsWith(".svg")) { share(text); return; }
        io.execute(() -> {
            try {
                Uri uri = LibraryShare.image(this, image);
                runOnUiThread(() -> {
                    Intent send = new Intent(Intent.ACTION_SEND).setType(ReaderDocument.fileType(image.getName()))
                        .putExtra(Intent.EXTRA_STREAM, uri).putExtra(Intent.EXTRA_TEXT, text)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    send.setClipData(ClipData.newRawUri("Xave figure", uri));
                    startActivity(Intent.createChooser(send, "Share highlights"));
                });
            } catch (Exception e) {
                runOnUiThread(() -> error("Couldn't share the figure. Check available storage."));
            }
        });
    }

    private void share(String text) {
        startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Share highlights"));
    }

    /** Your highlighted articles, most recently highlighted first. Each opens a page of its own highlights. */
    private void showNotes() { noteGroup = null; notesReturn = null; notesScreen(null); }

    /** The highlights of the article whose highlights file is name, in the order they appear in it. */
    private void showNoteGroup(String name) { noteGroup = name; notesScreen(name); }

    /** The list of highlighted articles when name is null, else one article's page. */
    private void notesScreen(String name) {
        destroySource();
        layout("notes"); document = null; currentFile = null;
        LinearLayout top = bar();
        top.addView(icon("‹", name == null ? "Back to library" : notesReturn != null ? "Back to article" : "Back to notes", v -> notesBack()));
        TextView title = label(name == null ? "Notes" : "", name == null ? 22 : 19);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setSingleLine(true); title.setEllipsize(TextUtils.TruncateAt.END);
        top.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        JSONObject[] shown = new JSONObject[1];
        if (name != null) top.addView(pill("Share", false, () -> { if (shown[0] != null) share(Highlights.shareText(shown[0], marks(shown[0]))); }));
        LinearLayout choose = bar();
        choose.setVisibility(View.GONE);
        choose.addView(icon("‹", "Stop selecting", v -> endNoteChoice()));
        TextView count = label("", 19);
        count.setTypeface(Typeface.DEFAULT_BOLD);
        choose.addView(count, new LinearLayout.LayoutParams(0, -2, 1));
        choose.addView(pill("Share", false, this::shareChosen));
        choose.addView(gap());
        choose.addView(pill("Delete", true, this::deleteChosen));
        divider(screen);
        LinearLayout entries = new LinearLayout(this);
        entries.setOrientation(LinearLayout.VERTICAL);
        ListView list = articleList(entries);
        int token = generation;
        File dir = notes();
        io.execute(() -> {
            List<Object[]> rows = new ArrayList<>();
            for (JSONObject group : Highlights.groups(dir)) {
                if (name != null && !name.equals(group.optString("name"))) continue;
                File article = new File(library(), group.optString("article"));
                if (!article.exists()) {
                    String source = group.optString("source");
                    article = ReaderDocument.capturable(source) ? findSaved(ReaderDocument.postKey(source)) : null;
                }
                if (name == null) { rows.add(new Object[]{group, null, article}); continue; }
                JSONArray marks = group.optJSONArray("highlights");
                for (int i = 0; marks != null && i < marks.length(); i++) {
                    File image = Highlights.image(dir, name, marks.optJSONObject(i));
                    rows.add(new Object[]{group, marks.optJSONObject(i), article, image == null ? null : thumbnail(image)});
                }
            }
            runOnUiThread(() -> {
                if (token != generation) return;
                if (name != null && rows.isEmpty()) { notesBack(); return; }
                if (rows.isEmpty()) {
                    TextView empty = label("Select text while reading and tap Highlight. Your highlights collect here, by article.", 17);
                    empty.setTextColor(muted()); empty.setPadding(0, dp(12), 0, dp(8));
                    entries.addView(empty);
                }
                if (name != null) {
                    shown[0] = (JSONObject)rows.get(0)[0];
                    title.setText(shown[0].optString("title", "Untitled"));
                    entries.addView(pageAbout(shown[0], (File)rows.get(0)[2], rows.size()));
                    divider(entries);
                }
                noteRows = new NoteRows(rows, top, choose, count);
                list.setAdapter(noteRows);
            });
        });
    }

    /** The line under an article page's title: where it's from, how many highlights, and a way into the article. */
    private View pageAbout(JSONObject group, File article, int highlights) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        String detail = group.optString("detail");
        TextView about = label((detail.isEmpty() ? "" : detail + " · ") + (article == null ? "Removed from library"
            : highlights == 1 ? "1 highlight" : highlights + " highlights"), 14);
        about.setTextColor(muted()); about.setSingleLine(true); about.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(about, new LinearLayout.LayoutParams(0, -2, 1));
        if (article != null) {
            TextView open = label("Open article", 14);
            open.setTypeface(Typeface.DEFAULT_BOLD); open.setMinHeight(dp(48)); open.setGravity(Gravity.CENTER);
            open.setPadding(dp(16), 0, dp(4), 0);
            open.setOnClickListener(v -> { if (noteRows == null || noteRows.chosen == null) openFromNotes(article, null); });
            announceAsButton(open);
            row.addView(open);
        }
        return row;
    }

    /** Back from Notes: an article's page returns to the reader it was opened from, else to the list, and the list to the library. */
    private void notesBack() {
        if (noteGroup == null) showLibrary();
        else if (notesReturn != null && notesReturn.isFile()) { File article = notesReturn; notesReturn = null; openSaved(article); }
        else showNotes();
    }

    /**
     * Opens article from its Notes page, at mark when there is one. Back comes to the page again, unless the page was
     * opened from this article's reader, so Back doesn't go round between the two.
     */
    private void openFromNotes(File article, JSONObject mark) {
        if (busy) return;
        fromNotes = notesReturn == null; notesReturn = null;
        pendingHighlight = mark;
        openSaved(article);
    }

    /** The open article's page in Notes, from the reader's menu. Back returns to the reader. */
    private void articleNotes() {
        JSONObject doc = document;
        File file = currentFile, dir = notes();
        if (doc == null || file == null) return;
        int token = generation;
        io.execute(() -> {
            JSONObject group = Highlights.group(dir, doc, file.getName());
            runOnUiThread(() -> {
                if (token != generation || group == null) return;
                notesReturn = file;
                showNoteGroup(group.optString("name"));
            });
        });
    }

    /** image scaled to fit 600 pixels square, or null when it can't be read. */
    private static Bitmap thumbnail(File image) {
        BitmapFactory.Options size = new BitmapFactory.Options();
        size.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(image.getPath(), size);
        BitmapFactory.Options sample = new BitmapFactory.Options();
        sample.inSampleSize = Integer.highestOneBit(Math.max(1, Math.max(size.outWidth, size.outHeight) / 600));
        Bitmap decoded = BitmapFactory.decodeFile(image.getPath(), sample);
        if (decoded == null) return null;
        float scale = Math.min(1f, 600f / Math.max(decoded.getWidth(), decoded.getHeight()));
        if (scale == 1f) return decoded;
        Bitmap small = Bitmap.createScaledBitmap(decoded, Math.max(1, Math.round(decoded.getWidth() * scale)),
            Math.max(1, Math.round(decoded.getHeight() * scale)), true);
        decoded.recycle();
        return small;
    }

    /** Long-press an article in the list, or a highlight on its page, to pick several to share or delete together. */
    private final class NoteRows extends BaseAdapter {
        final List<Object[]> rows;
        final View bar, choose;
        final TextView count;
        // Highlights picked while selecting, in no order; sharing takes them in the list's order. null when not selecting.
        Set<JSONObject> chosen;

        NoteRows(List<Object[]> rows, View bar, View choose, TextView count) {
            this.rows = rows; this.bar = bar; this.choose = choose; this.count = count;
        }

        void choose(Collection<JSONObject> marks, boolean on) {
            if (chosen == null) {
                chosen = Collections.newSetFromMap(new java.util.IdentityHashMap<>());
                bar.setVisibility(View.GONE); choose.setVisibility(View.VISIBLE);
            }
            if (on) chosen.addAll(marks); else chosen.removeAll(marks);
            int picked = 0;
            for (Object[] row : rows) if (row[1] == null ? chosen.containsAll(marks((JSONObject)row[0])) : chosen.contains(row[1])) picked++;
            count.setText(picked == 1 ? "1 selected" : picked + " selected");
            notifyDataSetChanged();
        }

        void stop() {
            chosen = null;
            choose.setVisibility(View.GONE); bar.setVisibility(View.VISIBLE);
            notifyDataSetChanged();
        }

        /** Drops a deleted highlight from its article's page, and leaves the page once it has none left. */
        void remove(Object[] entry) {
            if (noteRows != this) return;
            JSONObject group = (JSONObject)entry[0];
            JSONArray marks = group.optJSONArray("highlights");
            for (int i = 0; marks != null && i < marks.length(); i++) if (marks.opt(i) == entry[1]) { marks.remove(i); break; }
            rows.remove(entry);
            if (rows.isEmpty()) notesBack(); else notifyDataSetChanged();
        }

        @Override public int getCount() { return rows.size(); }
        @Override public Object[] getItem(int position) { return rows.get(position); }
        @Override public long getItemId(int position) { return position; }
        @Override public int getViewTypeCount() { return 2; }
        @Override public int getItemViewType(int position) { return rows.get(position)[1] == null ? 0 : 1; }

        @Override public View getView(int position, View reuse, android.view.ViewGroup parent) {
            Object[] row = rows.get(position);
            return row[1] == null ? groupRow(this, row) : noteRow(this, row);
        }
    }

    private void endNoteChoice() { if (noteRows != null) noteRows.stop(); }

    private static List<JSONObject> marks(JSONObject group) {
        List<JSONObject> marks = new ArrayList<>();
        JSONArray all = group.optJSONArray("highlights");
        for (int i = 0; all != null && i < all.length(); i++) marks.add(all.optJSONObject(i));
        return marks;
    }

    /** The articles a Notes screen shows, in its order. */
    private static Set<JSONObject> shownGroups(NoteRows rows) {
        Set<JSONObject> groups = new LinkedHashSet<>();
        for (Object[] row : rows.rows) groups.add((JSONObject)row[0]);
        return groups;
    }

    /** Each article's picked highlights in reading order, one block per article. */
    private void shareChosen() {
        NoteRows rows = noteRows;
        if (rows == null || rows.chosen == null || rows.chosen.isEmpty()) return;
        StringBuilder text = new StringBuilder();
        for (JSONObject group : shownGroups(rows)) {
            List<JSONObject> picked = new ArrayList<>();
            for (JSONObject mark : marks(group)) if (rows.chosen.contains(mark)) picked.add(mark);
            if (!picked.isEmpty()) text.append(text.length() == 0 ? "" : "\n\n").append(Highlights.shareText(group, picked));
        }
        share(text.toString());
    }

    private void deleteChosen() {
        NoteRows rows = noteRows;
        if (rows == null || rows.chosen == null || rows.chosen.isEmpty()) return;
        List<String[]> gone = new ArrayList<>();
        for (JSONObject group : shownGroups(rows))
            for (JSONObject mark : marks(group)) if (rows.chosen.contains(mark)) gone.add(new String[]{group.optString("name"), mark.optString("id")});
        File dir = notes();
        new AlertDialog.Builder(this).setMessage(gone.size() == 1 ? "Delete this highlight?" : "Delete " + gone.size() + " highlights?")
            .setNegativeButton("Cancel", null).setPositiveButton("Delete", (d,w) -> io.execute(() -> {
                try {
                    for (String[] mark : gone) Highlights.remove(dir, mark[0], mark[1]);
                } catch (Exception e) {
                    runOnUiThread(() -> error("Couldn't remove the highlights."));
                }
                runOnUiThread(() -> {
                    if (!"notes".equals(mode)) return;
                    if (noteGroup == null) showNotes(); else showNoteGroup(noteGroup);
                });
            })).show();
    }

    private View groupRow(NoteRows rows, Object[] entry) {
        JSONObject group = (JSONObject)entry[0];
        File article = (File)entry[2];
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        LinearLayout line = new LinearLayout(this);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.setPadding(0, dp(10), 0, dp(10));
        row.addView(line);
        divider(row);
        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        line.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
        TextView title = label(group.optString("title", "Untitled"), 18);
        title.setTypeface(Typeface.DEFAULT_BOLD); title.setPadding(dp(4), 0, dp(4), 0);
        clamp(title);
        List<JSONObject> marks = marks(group);
        String detail = group.optString("detail");
        TextView about = label((detail.isEmpty() ? "" : detail + " · ") + (article == null ? "Removed from library"
            : marks.size() == 1 ? "1 highlight" : marks.size() + " highlights"), 14);
        about.setTextColor(muted()); about.setPadding(dp(4), dp(3), dp(4), 0);
        text.addView(title);
        text.addView(about);
        if (rows.chosen != null) {
            CheckBox box = new CheckBox(this);
            box.setClickable(false); box.setFocusable(false);
            box.setButtonTintList(ColorStateList.valueOf(fg()));
            box.setChecked(rows.chosen.containsAll(marks));
            line.addView(box);
            line.setOnClickListener(v -> rows.choose(marks, !rows.chosen.containsAll(marks)));
            return row;
        }
        TextView more = label("›", 26);
        more.setTextColor(muted()); more.setPadding(dp(12), 0, dp(4), 0);
        line.addView(more);
        line.setOnClickListener(v -> showNoteGroup(group.optString("name")));
        line.setOnLongClickListener(v -> { rows.choose(marks, true); return true; });
        return row;
    }

    private View noteRow(NoteRows rows, Object[] entry) {
        JSONObject mark = (JSONObject)entry[1];
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        LinearLayout line = new LinearLayout(this);
        line.setGravity(Gravity.TOP);
        row.addView(line);
        divider(row);
        // A rule, not a grey fill, which dithers on e-ink, marks a highlight as a quote.
        View rule = new View(this);
        rule.setBackgroundColor(fg());
        LinearLayout.LayoutParams ruled = new LinearLayout.LayoutParams(dp(3), -1);
        ruled.setMargins(0, dp(12), 0, dp(12));
        line.addView(rule, ruled);
        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        text.setPadding(dp(12), dp(10), 0, dp(10));
        line.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
        if (entry[3] != null) {
            ImageView figure = new ImageView(this);
            figure.setImageBitmap((Bitmap)entry[3]);
            figure.setAdjustViewBounds(true); figure.setMaxHeight(dp(220));
            figure.setScaleType(ImageView.ScaleType.FIT_START);
            figure.setContentDescription(mark.optString("quote").isEmpty() ? "Figure" : mark.optString("quote"));
            text.addView(figure);
        }
        // An SVG has no thumbnail, since BitmapFactory can't draw one, so its caption stands for it.
        String words = mark.optString("quote").isEmpty() && entry[3] == null ? "Figure" : mark.optString("quote");
        if (!words.isEmpty()) {
            TextView quote = label(words, entry[3] != null ? 14 : 16);
            quote.setPadding(0, entry[3] != null ? dp(4) : 0, 0, 0); quote.setMaxLines(8); quote.setEllipsize(TextUtils.TruncateAt.END);
            text.addView(quote);
        }
        String note = mark.optString("note");
        if (!note.isEmpty()) {
            TextView said = label(note, 15);
            said.setTypeface(Typeface.defaultFromStyle(Typeface.ITALIC)); said.setPadding(0, dp(6), 0, 0);
            text.addView(said);
        }
        if (mark.optInt("at", -1) < 0) {
            TextView lost = label("Its place in the article wasn't found", 13);
            lost.setTextColor(muted()); lost.setPadding(0, dp(4), 0, 0);
            text.addView(lost);
        }
        if (rows.chosen != null) {
            CheckBox box = new CheckBox(this);
            box.setClickable(false); box.setFocusable(false);
            box.setButtonTintList(ColorStateList.valueOf(fg()));
            box.setChecked(rows.chosen.contains(mark));
            line.addView(box);
            line.setOnClickListener(v -> rows.choose(Collections.singletonList(mark), !rows.chosen.contains(mark)));
            return row;
        }
        line.setOnClickListener(v -> highlightSheet(rows, entry));
        line.setOnLongClickListener(v -> { rows.choose(Collections.singletonList(mark), true); return true; });
        return row;
    }

    /** What you can do with one highlight, in a sheet at the bottom of its article's page. */
    private void highlightSheet(NoteRows rows, Object[] entry) {
        JSONObject group = (JSONObject)entry[0], mark = (JSONObject)entry[1];
        File article = (File)entry[2];
        String name = group.optString("name");
        Dialog sheet = new Dialog(this);
        sheet.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16), dp(12), dp(16), dp(20));
        GradientDrawable edge = new GradientDrawable();
        edge.setColor(bg()); edge.setStroke(dp(2), fg());
        edge.setCornerRadii(new float[]{dp(16), dp(16), dp(16), dp(16), 0, 0, 0, 0});
        body.setBackground(edge);
        TextView quote = label(mark.optString("quote").isEmpty() ? "Figure" : mark.optString("quote"), 17);
        quote.setMaxLines(6); quote.setEllipsize(TextUtils.TruncateAt.END);
        body.addView(quote);
        String note = mark.optString("note");
        if (!note.isEmpty()) {
            TextView said = label(note, 15);
            said.setTypeface(Typeface.defaultFromStyle(Typeface.ITALIC)); said.setMaxLines(4); said.setEllipsize(TextUtils.TruncateAt.END);
            body.addView(said);
        }
        LinearLayout.LayoutParams wide = new LinearLayout.LayoutParams(-1, -2);
        wide.topMargin = dp(12);
        if (article != null) body.addView(pill("Open in article", true, () -> { sheet.dismiss(); openFromNotes(article, mark); }), wide);
        else {
            TextView gone = label("Removed from library. Save its link again to read it here.", 14);
            gone.setTextColor(muted());
            body.addView(gone, wide);
        }
        LinearLayout actions = new LinearLayout(this);
        LinearLayout.LayoutParams under = new LinearLayout.LayoutParams(-1, -2);
        under.topMargin = dp(8);
        body.addView(actions, under);
        actions.addView(pill("Share", false, () -> { sheet.dismiss(); shareHighlight(group, name, mark); }), new LinearLayout.LayoutParams(0, -2, 1));
        actions.addView(gap());
        actions.addView(pill("Note", false, () -> { sheet.dismiss(); editNote(group, name, mark, rows::notifyDataSetChanged); }), new LinearLayout.LayoutParams(0, -2, 1));
        actions.addView(gap());
        actions.addView(pill("Delete", false, () -> {
            sheet.dismiss();
            new AlertDialog.Builder(this).setMessage("Delete this highlight?").setNegativeButton("Cancel", null)
                .setPositiveButton("Delete", (d,w) -> removeHighlight(name, mark, () -> rows.remove(entry))).show();
        }), new LinearLayout.LayoutParams(0, -2, 1));
        sheet.setContentView(body);
        sheet.show();
        android.view.Window window = sheet.getWindow();
        if (window == null) return;
        window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        window.setGravity(Gravity.BOTTOM);
        window.setLayout(-1, -2);
        // No dimming, since a grey veil dithers on e-ink; the sheet's outline sets it apart.
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
    }

    private void chooseTheme() {
        String[] values = {"system", "light", "dark"};
        int checked = Arrays.asList(values).indexOf(getPreferences(0).getString("theme", "system"));
        new AlertDialog.Builder(this).setTitle("Theme")
            .setSingleChoiceItems(new String[]{"System default", "Light (best for e-ink)", "Dark"}, checked, (dialog,which) -> {
                dialog.dismiss();
                if (which == checked) return;
                getPreferences(0).edit().putString("theme", values[which]).apply();
                recreate();
            }).show();
    }

    void settings() {
        SharedPreferences prefs = getPreferences(0);
        Dialog dialog = new Dialog(this, dark ? android.R.style.Theme_Material_NoActionBar : android.R.style.Theme_Material_Light_NoActionBar);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(bg());
        page.setPadding(dp(20), dp(12), dp(20), dp(12));
        page.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(dp(20) + insets.getSystemWindowInsetLeft(), dp(12) + insets.getSystemWindowInsetTop(),
                dp(20) + insets.getSystemWindowInsetRight(), dp(12) + insets.getSystemWindowInsetBottom());
            return insets;
        });
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = label("Settings", 28);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        header.addView(pill("Done", false, dialog::dismiss));
        page.addView(header);
        ScrollView scroll = new ScrollView(this);
        LinearLayout rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(rows);
        page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        section(rows, "Reading");
        boolean flip = prefs.getBoolean("flipPages", false);
        setting(rows, "Reading mode  ·  " + (flip ? "Flip pages" : "Scroll"), () ->
            new AlertDialog.Builder(this).setTitle("Reading mode")
                .setSingleChoiceItems(new String[]{"Scroll", "Flip pages"}, flip ? 1 : 0, (picker, which) -> {
                    picker.dismiss();
                    prefs.edit().putBoolean("flipPages", which == 1).apply();
                    dialog.dismiss();
                    if (!"reader".equals(mode)) return;
                    if (which == 1) pages();
                    else if (paper != null) paper.dismiss();
                }).show());
        String theme = prefs.getString("theme", "system");
        setting(rows, "Theme  ·  " + ("system".equals(theme) ? "System" : dark ? "Dark" : "Light"), () -> {
            dialog.dismiss();
            chooseTheme();
        });
        LinearLayout sizes = new LinearLayout(this);
        sizes.setGravity(Gravity.CENTER_VERTICAL);
        sizes.addView(label("Text size", 18), new LinearLayout.LayoutParams(0, -2, 1));
        TextView value = label(zoomPercent(), 17);
        TextView smaller = pill("A−", false, () -> { changeZoom(zoom - 10); value.setText(zoomPercent()); });
        TextView larger = pill("A+", false, () -> { changeZoom(zoom + 10); value.setText(zoomPercent()); });
        smaller.setContentDescription("Smaller text");
        larger.setContentDescription("Larger text");
        sizes.addView(smaller);
        sizes.addView(value);
        sizes.addView(larger);
        rows.addView(sizes);
        setting(rows, "Reset text size", () -> {
            changeZoom(systemZoom());
            prefs.edit().remove("zoom").apply();
            value.setText(zoomPercent());
        });
        section(rows, "Page turns");
        toggle(rows, "Use volume keys", "volumePages", false);
        toggle(rows, "Tap left to go forward", "reverseTaps", false);
        section(rows, "Saving");
        toggle(rows, "Review before saving", "review", true);
        section(rows, "Xave");
        setting(rows, "Sign out of all sites", this::signOut);
        setting(rows, "About", this::about);
        dialog.setContentView(page);
        dialog.show();
        dialog.getWindow().setLayout(-1, -1);
    }

    private void setting(LinearLayout rows, String name, Runnable action) {
        TextView row = label(name, 18);
        row.setMinHeight(dp(52));
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setOnClickListener(v -> action.run());
        rows.addView(row);
    }

    private void toggle(LinearLayout rows, String name, String key, boolean refreshLibrary) {
        android.widget.CheckBox box = new android.widget.CheckBox(this);
        box.setText(name);
        box.setTextSize(18);
        box.setTextColor(fg());
        box.setMinHeight(dp(52));
        box.setChecked(getPreferences(0).getBoolean(key, false));
        box.setOnCheckedChangeListener((v, checked) -> {
            getPreferences(0).edit().putBoolean(key, checked).apply();
            if (refreshLibrary && "library".equals(mode)) fillLibrary();
        });
        rows.addView(box);
    }


    private void deleteCurrent() {
        File target = currentFile;
        if (target == null || busy) return;
        busy = true; int token = generation;
        io.execute(() -> {
            try {
                File moved;
                synchronized (deleting) { moved = DocumentFiles.trash(target); }
                // Back while it moves still lands in the library, which then offers Undo for it.
                runOnUiThread(() -> { if (!isDestroyed() && (token == generation || "library".equals(mode))) { trashed = Collections.singletonList(moved); showLibrary(); } });
            } catch (Exception e) { runOnUiThread(() -> { if (token == generation) { busy = false; error("Couldn't delete this item."); } }); }
        });
    }

    private String zoomPercent() {
        return java.text.NumberFormat.getPercentInstance().format(zoom / 100.0);
    }

    private void changeZoom(int size) {
        zoom = Math.max(70, Math.min(190, size));
        getPreferences(0).edit().putInt("zoom", zoom).apply();
        // Flip pages has a size of its own once you change it there, which this replaces.
        getPreferences(0).edit().remove("paperSize").apply();
        if (paper != null) paper.zoom(zoom);
        if ("reader".equals(mode) && browser != null) browser.getSettings().setTextZoom(zoom);
    }

    /** Reading text starts at the system font size, in the 10% steps that A− and A+ use. */
    private int systemZoom() {
        return Math.max(70, Math.min(190, Math.round(getResources().getConfiguration().fontScale * 10) * 10));
    }

    private void sendLibrary() {
        show(new AlertDialog.Builder(this).setTitle("Send your whole library?")
            .setMessage("The ZIP contains articles, images and reading progress. Anyone with the file can read it. On the other device, choose Library files, then Restore from backup.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Choose where", (dialog, which) -> {
                int token = generation;
                Toast.makeText(this, "Preparing library…", Toast.LENGTH_SHORT).show();
                files.execute(() -> {
                    File file = LibraryShare.create(this);
                    try (OutputStream out = new BufferedOutputStream(Files.newOutputStream(file.toPath()), 65536)) {
                        LibraryBackup.write(getFilesDir(), out, positions(Arrays.asList(newestFirst(library()))));
                    } catch (Exception e) {
                        file.delete();
                        runOnUiThread(() -> error(e instanceof LibraryBackup.TooBig ? "Couldn't prepare your library. " + e.getMessage()
                            : "Couldn't prepare your library. Check available storage."));
                        return;
                    }
                    runOnUiThread(() -> {
                        if (token == generation && foreground) { chooseReceiver(file); return; }
                        // Waits for you to return. Kept in storage, since Android can end the process while you're away.
                        getPreferences(0).edit().putString("toSend", file.getPath()).apply();
                        MainActivity now = onScreen.get();
                        if (now != null && now.foreground) now.offerToSend();
                    });
                });
            }));
    }

    private void chooseReceiver(File file) {
        Uri uri = LibraryShare.uri(this, file);
        Intent send = new Intent(Intent.ACTION_SEND).setType("application/zip")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        send.setClipData(ClipData.newRawUri("Xave library", uri));
        startActivity(Intent.createChooser(send, "Send library"));
    }

    private void offerToSend() {
        String path = getPreferences(0).getString("toSend", null);
        if (path == null) return;
        getPreferences(0).edit().remove("toSend").apply();
        File file = new File(path);
        if (!file.isFile() || System.currentTimeMillis() - file.lastModified() >= LibraryShare.LIFETIME) return;
        show(new AlertDialog.Builder(this).setMessage("Your library is ready to send.")
            .setNegativeButton("Cancel", (dialog, which) -> file.delete())
            .setPositiveButton("Choose where", (dialog, which) -> chooseReceiver(file)));
    }

    private void backUp() {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/zip")
            .putExtra(Intent.EXTRA_TITLE, "xave-library-" + new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(new Date()) + ".zip");
        try { startActivityForResult(intent, 2); }
        catch (android.content.ActivityNotFoundException e) { error("This device has no file picker."); }
    }

    private void restore() {
        // Some file managers label zip files as generic binary data, so those are offered too.
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/zip", "application/x-zip-compressed", "application/octet-stream"});
        try { startActivityForResult(intent, 3); }
        catch (android.content.ActivityNotFoundException e) { error("This device has no file picker."); }
    }

    private void signOut() {
        show(new AlertDialog.Builder(this).setTitle("Sign out of all sites?").setMessage("Xave signs you out of every site, including X and Substack. Your library stays.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Sign out", (d,w) -> {
                CookieManager.getInstance().removeAllCookies(null);
                CookieManager.getInstance().flush();
                android.webkit.WebStorage.getInstance().deleteAllData();
                Toast.makeText(this, "Signed out of all sites", Toast.LENGTH_SHORT).show();
            }));
    }

    private void about() {
        String version;
        try { version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception e) { version = ""; }
        show(new AlertDialog.Builder(this).setTitle("Xave " + version)
            .setMessage("Save posts, articles, PDFs and selected text to read offline.\n\nIf a capture looks wrong, report it and include a public link when available.")
            .setPositiveButton("Close", null)
            .setNeutralButton("How to use", (d,w) -> openInBrowser("https://github.com/dkholode/xave#use"))
            .setNegativeButton("Report a problem", (d,w) -> openInBrowser("https://github.com/dkholode/xave/issues/new?template=capture-problem.yml")));
    }

    private void exportDocument() {
        // Both exports would show the images as missing.
        if (documentSaving) { error("Images are still saving. Try again in a moment."); return; }
        new AlertDialog.Builder(this).setTitle("Export")
            .setItems(new String[]{"HTML file", "Print or save as PDF"}, (dialog,which) -> {
                if (which == 1) {
                    if (browser.getProgress() < 100) { error("The article is still loading. Try again in a moment."); return; }
                    try {
                        ((PrintManager)getSystemService(PRINT_SERVICE)).print("Xave", browser.createPrintDocumentAdapter("Xave"), null);
                    } catch (Exception e) { error("This device can't print. Export an HTML file instead."); }
                } else {
                    pendingExportFile = currentFile.getName();
                    Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                    intent.addCategory(Intent.CATEGORY_OPENABLE); intent.setType("text/html");
                    intent.putExtra(Intent.EXTRA_TITLE, fileTitle(document.optString("title", "xave")) + ".html");
                    try { startActivityForResult(intent, 1); }
                    catch (android.content.ActivityNotFoundException e) {
                        pendingExportFile = null;
                        error("This device has no file picker.");
                    }
                }
            }).show();
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == 72) {
            if (result == RESULT_OK && data != null && data.getData() != null) importPdf(data.getData());
            return;
        }
        if (request == 1) {
            String filename = pendingExportFile; pendingExportFile = null;
            if (result != RESULT_OK || data == null || data.getData() == null || filename == null) return;
            Uri target = data.getData();
            files.execute(() -> {
                try {
                    File saved = new File(library(), filename);
                    JSONObject doc = new JSONObject(new String(Files.readAllBytes(saved.toPath()), StandardCharsets.UTF_8));
                    File images = DocumentFiles.images(saved);
                    Map<String, ReaderDocument.Picture> sizes = pictures(doc, saved, false, false);
                    // Random, so nothing in the article reads as one of its images.
                    String token = UUID.randomUUID() + "/";
                    String html = ReaderDocument.html(doc, name -> {
                        ReaderDocument.Picture size = sizes.get(name);
                        return size == null ? null : new ReaderDocument.Picture(token + name, size.width, size.height, 1);
                    });
                    writeTo(target, out -> DocumentFiles.writeHtml(html, token, images, out));
                    runOnUiThread(() -> Toast.makeText(this, "Exported", Toast.LENGTH_SHORT).show());
                } catch (Exception e) { runOnUiThread(() -> error("Couldn't export the file.")); }
            });
        } else if (request == 4) {
            ArrayList<String> names = pendingEpub; pendingEpub = null;
            if (result != RESULT_OK || data == null || data.getData() == null || names == null) return;
            Uri target = data.getData();
            files.execute(() -> {
                try {
                    int[] count = {0};
                    writeTo(target, out -> count[0] = exportBook(names, out));
                    int added = count[0];
                    runOnUiThread(() -> Toast.makeText(this, "Exported " + added + (added == 1 ? " item" : " items"), Toast.LENGTH_SHORT).show());
                } catch (Exception e) {
                    runOnUiThread(() -> error("Couldn't export the book. Check available storage."));
                }
            });
        } else if ((request == 2 || request == 3) && result == RESULT_OK && data != null && data.getData() != null) {
            Uri target = data.getData();
            Runnable work = () -> {
                try {
                    int[] written = {0};
                    int count;
                    if (request == 2) {
                        writeTo(target, out -> written[0] = LibraryBackup.write(getFilesDir(), out, positions(Arrays.asList(newestFirst(library())))));
                        count = written[0];
                    } else {
                        try (InputStream in = getContentResolver().openInputStream(target)) {
                            if (in == null) throw new Exception("File picker returned no input stream");
                            // Restore moves an article in before its images, so a retry publishing in between would lose its images.
                            synchronized (deleting) { count = restoreLibrary(in); }
                        }
                    }
                    String items = count + (count == 1 ? " item" : " items");
                    runOnUiThread(() -> {
                        Toast.makeText(this, (request == 2 ? "Backed up " : "Restored ") + items, Toast.LENGTH_SHORT).show();
                        MainActivity now = onScreen.get();
                        if (request == 3 && now != null && "library".equals(now.mode) && !now.isDestroyed()) now.fillLibrary();
                    });
                } catch (Exception e) {
                    String limit = e instanceof LibraryBackup.TooBig ? e.getMessage() : null;
                    runOnUiThread(() -> error(request == 2 ? "Couldn't save the backup. " + (limit != null ? limit : "Check available storage.")
                        : "Couldn't read this backup. " + (limit != null ? limit : "Choose an Xave backup file.")));
                }
            };
            if (request == 2) files.execute(work);
            // Opening an item waits for a restore, since closing it would save its place over the one the restore brought.
            else io.execute(() -> { try { files.submit(work).get(); } catch (Exception ignored) { } });
        }
    }

    private interface Writing { void to(OutputStream out) throws Exception; }

    private void writeTo(Uri target, Writing writing) throws Exception {
        // "wt", since "w" alone keeps the end of a longer file being replaced on Android 10 and later.
        OutputStream opened = getContentResolver().openOutputStream(target, "wt");
        if (opened == null) throw new Exception("File picker returned no output stream");
        // A ZIP is written 512 bytes at a time, each a system call without the buffer.
        try (OutputStream out = new BufferedOutputStream(opened, 65536)) {
            writing.to(out);
        } catch (Exception e) {
            // Writing had begun, so the file the picker gave, new or one being replaced, holds part of an export, which is a broken one.
            try { android.provider.DocumentsContract.deleteDocument(getContentResolver(), target); } catch (Exception ignored) { }
            throw e;
        }
    }

    /** Writes one chapter at a time, skipping items deleted since you chose them, and returns how many it added. */
    private int exportBook(List<String> names, OutputStream out) throws Exception {
        List<File> drawn = new ArrayList<>();
        try {
            Epub book = new Epub(out);
            String first = null;
            int added = 0;
            for (String name : names) {
                File saved = new File(library(), name);
                JSONObject doc;
                try { doc = readSavedDocument(saved); } catch (java.nio.file.NoSuchFileException gone) { continue; }
                File images = DocumentFiles.images(saved);
                Map<String, ReaderDocument.Picture> sizes = pictures(doc, saved, false, false);
                Map<String, File> used = new LinkedHashMap<>();
                String chapter = ReaderDocument.xhtml(doc, file -> {
                    ReaderDocument.Picture size = sizes.get(file);
                    if (size == null) return null;
                    File image = new File(images, file);
                    String called = file;
                    // Book readers needn't show AVIF, so it goes in as a PNG.
                    if (file.endsWith(".avif")) {
                        image = png(image);
                        if (image == null) return null;
                        drawn.add(image);
                        called = file + ".png";
                    }
                    used.put(called, image);
                    return new ReaderDocument.Picture(book.imageHref(called), size.width, size.height, 1);
                });
                String title = ReaderDocument.summary(doc).optString("title");
                book.add(title, chapter, used);
                for (File image : drawn) image.delete();
                drawn.clear();
                if (first == null) first = title;
                added++;
            }
            if (added == 0) throw new Exception("Every item was deleted");
            book.finish(added == 1 ? first : "Xave · " + added + " items");
            return added;
        } finally {
            for (File image : drawn) image.delete();
        }
    }

    /** A PNG copy of an image in a temporary file, or null when this Android version can't decode it. */
    private File png(File image) {
        Bitmap bitmap = null;
        File copy = null;
        try {
            bitmap = BitmapFactory.decodeFile(image.getPath());
            if (bitmap == null) return null;
            copy = File.createTempFile("export", ".png", getCacheDir());
            try (OutputStream out = Files.newOutputStream(copy.toPath())) {
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) throw new IOException("Couldn't convert an image");
            }
            return copy;
        } catch (IOException | OutOfMemoryError e) {
            if (copy != null) copy.delete();
            return null;
        } finally {
            if (bitmap != null) bitmap.recycle();
        }
    }

    private File library() { File dir = new File(getFilesDir(), "library"); dir.mkdirs(); return dir; }

    private Map<String, Float> positions(List<File> files) {
        Map<String, Float> positions = new HashMap<>();
        SharedPreferences prefs = getPreferences(0);
        for (File file : files) positions.put(file.getName(), prefs.getFloat("position:" + file.getName(), 0));
        return positions;
    }

    private int restoreLibrary(InputStream in) throws Exception {
        Map<String, Float> incoming = new HashMap<>();
        int count = LibraryBackup.read(in, getFilesDir(), LibraryBackup.TOTAL_BYTES, incoming);
        SharedPreferences prefs = getPreferences(0);
        SharedPreferences.Editor edit = prefs.edit();
        for (Map.Entry<String, Float> entry : incoming.entrySet()) {
            String key = "position:" + entry.getKey();
            if (entry.getValue() > prefs.getFloat(key, 0)) edit.putFloat(key, entry.getValue());
        }
        edit.apply();
        return count;
    }

    private void rememberPosition() {
        if (paper != null) return;
        if (!positioned || !"reader".equals(mode) || browser == null || currentFile == null) return;
        if (restoredScroll == browser.getScrollY()) return;
        restoredScroll = -1;
        // A page that hasn't laid out yet measures nothing, which would look like an item that fits on the screen.
        if (browser.getContentHeight() == 0 || browser.getHeight() == 0) return;
        float range = browser.getContentHeight() * browser.getScale() - browser.getHeight();
        // An item that fits on the screen has been read once it shows.
        float ratio = range <= dp(2) ? 1 : Math.max(0, Math.min(1, browser.getScrollY() / range));
        getPreferences(0).edit().putFloat("position:" + currentFile.getName(), ratio).apply();
    }

    @Override protected void onStop() {
        super.onStop();
        // Starting a job resumes timers in every WebView, including a sign-in page kept for Back.
        if (sourceBrowser == null && (browser == null || !onX(mode))) allowBackgroundCapture();
    }

    private void allowBackgroundCapture() {
        CaptureJob.foreground(false);
        CaptureJob.schedule(this);
    }

    @Override protected void onPause() {
        foreground = false;
        rememberPosition();
        // WebView.onPause stops media but not page scripts; pauseTimers stops JavaScript in every WebView.
        if (browser != null) { browser.onPause(); browser.pauseTimers(); }
        super.onPause();
    }
    @Override protected void onRestart() {
        super.onRestart();
        CaptureJob.foreground(true);
        UpdateJob.catchUp(this);
        if ("library".equals(mode) && libraryEntries != null) fillLibrary();
        // Coming back to an import isn't opening Xave, and the links it leaves for later must wait for the next time you do.
        if (!"import".equals(mode)) checkShared = true;
    }
    @Override protected void onResume() {
        super.onResume();
        foreground = true;
        if (browser != null) { browser.onResume(); syncTimers(); }
        if (pollHeld) {
            pollHeld = false;
            if (autoSave == null) pollStatus();
        }
        if (checkShared && "library".equals(mode)) { checkShared = false; saveShared(); }
        offerToSend();
    }
    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_BACKGROUND) index.clear();
    }
    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        // Android lets an app read the clipboard only while it has focus.
        if (hasFocus && "library".equals(mode) && !busy) offerCopiedLink();
    }

    /** Offers to save an X or Substack link you copied since Xave last looked, once per copy. */
    private void offerCopiedLink() {
        if (selecting) return;
        ClipboardManager clipboard = (ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
        ClipDescription about = clipboard == null ? null : clipboard.getPrimaryClipDescription();
        if (about == null) return;
        SharedPreferences prefs = getPreferences(0);
        // Reading the clip makes Android tell you Xave pasted it, so only a newer copy than the last one is read.
        long copied = about.getTimestamp();
        if (copied <= prefs.getLong("copiedSeen", 0)) return;
        prefs.edit().putLong("copiedSeen", copied).apply();
        // A newer copy replaces the offer for the one before, even when it isn't a link.
        copiedOffer.setVisibility(View.GONE);
        if (!about.hasMimeType("text/*")) return;
        ClipData clip = clipboard.getPrimaryClip();
        // Not coerceToText, which reads a copied file on this thread.
        CharSequence text = clip == null || clip.getItemCount() == 0 ? null : clip.getItemAt(0).getText();
        String link = text == null ? null : ReaderDocument.sharedLink(text.toString());
        if (link == null || !ReaderDocument.capturable(link)) return;
        String host = Uri.parse(link).getHost();
        // Any web page could be a blog post, so only links that are clearly posts are offered.
        if (!ReaderDocument.xHost(host) && !"t.co".equalsIgnoreCase(host) && (host == null || !host.toLowerCase(java.util.Locale.ROOT).matches("(.+\\.)?substack\\.com"))) return;
        String url = ReaderDocument.loadable(link), key = ReaderDocument.postKey(url);
        int token = generation;
        io.execute(() -> {
            boolean known = key != null && savedKeys().contains(key);
            runOnUiThread(() -> {
                if (!known && token == generation && "library".equals(mode) && copied == prefs.getLong("copiedSeen", 0)) showCopied(url);
            });
        });
    }

    private void showCopied(String url) {
        copiedOffer.removeAllViews();
        TextView ask = label("Save the link you copied?\n" + ReaderDocument.shortLink(url), 15);
        copiedOffer.addView(ask, new LinearLayout.LayoutParams(0, -2, 1));
        copiedOffer.addView(pill("Save", true, () -> { copiedOffer.setVisibility(View.GONE); openLink(url); }));
        copiedOffer.addView(icon("×", "Dismiss", v -> copiedOffer.setVisibility(View.GONE)));
        copiedOffer.setVisibility(View.VISIBLE);
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        // Touching the capture screen means you want to look first, such as to sign in or scroll.
        if ("online".equals(mode) && autoSave != null && event.getActionMasked() == MotionEvent.ACTION_DOWN) stopAutoSave(REVIEW_TIP);
        return super.dispatchTouchEvent(event);
    }
    @Override public void onBackPressed() {
        // Only the capture just made keeps its loaded page, so Back from it returns there.
        if ("reader".equals(mode) && !trail.isEmpty()) returnToArticle();
        else if ("reader".equals(mode) && sourceBrowser != null) openOnline(document.optString("source"));
        else if ("reader".equals(mode) && fromNotes) showNoteGroup(noteGroup);
        else if ("online".equals(mode) && browser != null && browser.canGoBack()) browser.goBack();
        else if ("import".equals(mode)) stopImport();
        else if ("bookmarks".equals(mode) && choices.getVisibility() == View.VISIBLE) showBookmarkPage();
        else if ("bookmarks".equals(mode) && browser != null && browser.canGoBack() && !bookmarksPage(browser.getUrl())) browser.goBack();
        else if ("library".equals(mode) && selecting) endSelection();
        else if ("notes".equals(mode) && noteRows != null && noteRows.chosen != null) endNoteChoice();
        else if ("notes".equals(mode)) notesBack();
        else if ("library".equals(mode) && search.getVisibility() == View.VISIBLE) { search.setText(""); search.setVisibility(View.GONE); }
        else if (!"library".equals(mode)) showLibrary();
        else super.onBackPressed();
    }
    @Override protected void onDestroy() {
        if (paper != null) { paper.dismiss(); paper = null; }
        currentFile = null;
        generation++;
        searchRun++;
        ui.removeCallbacks(poll);
        ui.removeCallbacks(undoTimer);
        if (imageViewer != null) imageViewer.dismiss();
        if (browser != null) browser.destroy();
        for (WebView view : capturing) if (view != browser) view.destroy();
        capturing.clear();
        destroySource();
        if (onScreen.get() == this && !isChangingConfigurations()) allowBackgroundCapture();
        // Leaving for good ends Undo; recreated for a configuration change, the batch comes back from instance state.
        // shutdown, not shutdownNow, so the deletion queued here still runs.
        if (isFinishing()) endUndo();
        io.shutdown();
        super.onDestroy();
    }
    private void error(String message) {
        // Background work can finish after this screen is gone, and a dialog then would crash.
        if (isFinishing() || isDestroyed()) return;
        show(new AlertDialog.Builder(this).setMessage(message).setPositiveButton("OK", null));
    }

    /** Shows the dialog with its message lines evened out like label()'s, since some devices center them. */
    @android.annotation.SuppressLint("WrongConstant")
    private static void show(AlertDialog.Builder dialog) {
        TextView message = dialog.show().findViewById(android.R.id.message);
        if (message != null) message.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_BALANCED);
    }
}
