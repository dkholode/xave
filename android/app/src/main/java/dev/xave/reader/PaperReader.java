package dev.xave.reader;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.text.Layout;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.style.UnderlineSpan;
import android.view.ActionMode;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class PaperReader extends Dialog {
    private final MainActivity activity;
    private final SharedPreferences prefs;
    private final File file;
    private final String text;
    private final TextView body, progress, previous, next;
    private final LinearLayout top, bottom;
    private final List<Integer> pages = new ArrayList<>();
    private final boolean dark;
    private int page, offset, width, height;
    private boolean hidden;
    // Highlights as [start, end) in text, underlined on the page that shows them.
    private List<int[]> marks = Collections.emptyList();
    private ActionMode selection;
    // A tap that only clears a selection doesn't turn the page.
    private boolean selectedAtDown;
    // When the last tap was handled, and whether the current touch came soon enough after to be taps alone, which the
    // text would otherwise read as a double tap that selects a word.
    private long tappedAt;
    private boolean tapsOnly;
    private final Runnable restoreBottom = this::restoreBottom;

    // Layout's constants work on Android 8. The equivalent LineBreaker constants need Android 10.
    @android.annotation.SuppressLint("WrongConstant")
    PaperReader(MainActivity activity, File file, String text, int start, boolean dark, int zoom) {
        super(activity, android.R.style.Theme_Material_NoActionBar_Fullscreen);
        this.activity = activity;
        this.file = file;
        this.text = text;
        this.dark = dark;
        prefs = activity.getPreferences(0);
        offset = Math.max(0, Math.min(start, text.length() - 1));
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().setBackgroundDrawable(new ColorDrawable(dark ? Color.BLACK : Color.WHITE));
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(15), dp(8), dp(15), dp(8));
        top = row(root);
        control(top, "Back", this::cancel);
        control(top, "Options", this::options);
        // Selectable text takes taps for itself, so page turns come from single taps seen before it does.
        GestureDetector taps = new GestureDetector(activity, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onSingleTapUp(MotionEvent event) {
                if (selectedAtDown) return false;
                tappedAt = event.getEventTime();
                tap(event.getX());
                return false;
            }
        });
        // Every tap turns a page, including the second of two quick ones.
        taps.setOnDoubleTapListener(null);
        body = new TextView(activity) {
            @Override public boolean dispatchTouchEvent(MotionEvent event) {
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    selectedAtDown = hasSelection();
                    tapsOnly = event.getEventTime() - tappedAt < ViewConfiguration.getDoubleTapTimeout();
                }
                taps.onTouchEvent(event);
                return tapsOnly || super.dispatchTouchEvent(event);
            }
        };
        body.setTypeface(Typeface.SERIF);
        body.setTextColor(dark ? Color.WHITE : Color.BLACK);
        body.setTextSize(prefs.getFloat("paperSize", size(zoom)));
        body.setLineSpacing(0, 1.26f);
        body.setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE);
        body.setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE);
        body.setIncludeFontPadding(false);
        body.setTextIsSelectable(true);
        body.setHighlightColor(dark ? 0x66FFFFFF : 0x40000000);
        body.setCustomSelectionActionModeCallback(new ActionMode.Callback() {
            @Override public boolean onCreateActionMode(ActionMode mode, Menu menu) {
                selection = mode;
                menu.add(Menu.NONE, R_HIGHLIGHT, 0, "Highlight");
                return true;
            }
            @Override public boolean onPrepareActionMode(ActionMode mode, Menu menu) { return false; }
            @Override public boolean onActionItemClicked(ActionMode mode, MenuItem item) {
                if (item.getItemId() != R_HIGHLIGHT) return false;
                int start = pages.get(page), from = Math.min(body.getSelectionStart(), body.getSelectionEnd()),
                    to = Math.max(body.getSelectionStart(), body.getSelectionEnd());
                mode.finish();
                if (!text.substring(start + from, start + to).trim().isEmpty()) activity.highlightPassage(start + from, start + to);
                return true;
            }
            @Override public void onDestroyActionMode(ActionMode mode) { if (selection == mode) selection = null; }
        });
        root.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
        bottom = row(root);
        previous = control(bottom, "Previous", () -> turn(-1));
        progress = control(bottom, "", null);
        next = control(bottom, "Next", () -> turn(1));
        body.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> {
            if (width != r-l || height != b-t) { width = r-l; height = b-t; paginate(); }
        });
        setContentView(root);
    }

    private static final int R_HIGHLIGHT = 1;

    private void tap(float touchX) {
        float x = touchX / Math.max(1, width);
        if (x > .33f && x < .67f) fullScreen(!hidden);
        else turn((x < .33f) == prefs.getBoolean("reverseTaps", false) ? 1 : -1);
    }

    private static float size(int zoom) { return 19f * zoom / 100; }

    /** Follows the text size in Settings, on the page that shows the same words. */
    void zoom(int zoom) {
        body.setTextSize(size(zoom));
        paginate();
    }

    /** Underlines these ranges of the text, on this page and the ones you turn to. */
    void mark(List<int[]> ranges) {
        marks = ranges;
        if (!pages.isEmpty()) showAt(offset);
    }

    /** Shows label and actions in place of the page controls for a few seconds. */
    void notice(String label, String[] actions, Runnable[] runs) {
        bottom.removeCallbacks(restoreBottom);
        bottom.removeAllViews();
        TextView said = control(bottom, label, null);
        said.setTypeface(Typeface.DEFAULT);
        for (int i = 0; i < actions.length; i++) {
            Runnable run = runs[i];
            control(bottom, actions[i], () -> { restoreBottom(); run.run(); });
        }
        if (hidden) fullScreen(false);
        bottom.postDelayed(restoreBottom, activity.highlightedTime());
    }

    private void restoreBottom() {
        bottom.removeCallbacks(restoreBottom);
        if (progress.getParent() == bottom) return;
        bottom.removeAllViews();
        bottom.addView(previous);
        bottom.addView(progress);
        bottom.addView(next);
    }
    private int dp(int n) { return (int)(n * getContext().getResources().getDisplayMetrics().density); }
    private void toast(String message) { Toast.makeText(activity, message, Toast.LENGTH_LONG).show(); }

    private LinearLayout row(LinearLayout root) {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER);
        root.addView(row, new LinearLayout.LayoutParams(-1, -2));
        return row;
    }

    private TextView control(LinearLayout row, String title, Runnable action) {
        TextView view = new TextView(activity);
        view.setText(title);
        view.setGravity(Gravity.CENTER);
        view.setTextColor(dark ? Color.WHITE : Color.BLACK);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setTextSize(15);
        view.setMinHeight(dp(48));
        if (action != null) view.setOnClickListener(v -> action.run());
        row.addView(view, new LinearLayout.LayoutParams(0, -2, 1));
        return view;
    }

    private void fullScreen(boolean hide) {
        hidden = hide;
        top.setVisibility(hide ? View.GONE : View.VISIBLE);
        bottom.setVisibility(hide ? View.GONE : View.VISIBLE);
        getWindow().getDecorView().setSystemUiVisibility(hide ? View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_FULLSCREEN : View.SYSTEM_UI_FLAG_VISIBLE);
    }

    private void options() {
        boolean reversed = prefs.getBoolean("reverseTaps", false);
        new AlertDialog.Builder(activity).setTitle("Reading options").setItems(new String[]{
            "Full screen", reversed ? "Tap right to go forward" : "Tap left to go forward",
            "Smaller text", "Larger text", "Settings", "Article actions"}, (dialog, which) -> {
                if (which == 0) fullScreen(true);
                else if (which == 1) prefs.edit().putBoolean("reverseTaps", !reversed).apply();
                else if (which == 4) activity.settings();
                else if (which == 5) activity.readerOptions(top);
                else {
                    float size = body.getTextSize() / getContext().getResources().getDisplayMetrics().scaledDensity;
                    float next = Math.max(12, Math.min(40, size + (which == 2 ? -2 : 2)));
                    prefs.edit().putFloat("paperSize", next).apply();
                    body.setTextSize(next);
                    paginate();
                }
            }).show();
    }

    // Lay out once at the actual column width. A page break always falls at a complete line.
    private void paginate() {
        if (width < 1 || height < 1) return;
        StaticLayout.Builder builder = StaticLayout.Builder.obtain(text, 0, text.length(), new TextPaint(body.getPaint()), width)
            .setIncludePad(false).setLineSpacing(0, 1.26f);
        // As the TextView that shows the page does, or lines with emoji or other scripts measure shorter here than they
        // draw and a page's last lines fall off the screen.
        if (Build.VERSION.SDK_INT >= 28) builder.setUseLineSpacingFromFallbacks(true);
        StaticLayout layout = builder.build();
        pages.clear();
        int first = 0;
        for (int i = 0; i < layout.getLineCount(); i++) {
            if (i > first && layout.getLineBottom(i) - layout.getLineTop(first) > height) first = i;
            if (first == i && layout.getLineStart(i) < text.length()) pages.add(layout.getLineStart(i));
        }
        showAt(offset);
        if (pages.size() == 1) save(true);
    }

    private void showAt(int at) {
        if (pages.isEmpty()) return;
        offset = Math.min(at, text.length() - 1);
        int index = java.util.Collections.binarySearch(pages, offset);
        page = index >= 0 ? index : Math.max(0, -index - 2);
        int start = pages.get(page), end = page + 1 < pages.size() ? pages.get(page + 1) : text.length();
        if (selection != null) selection.finish();
        SpannableString shown = new SpannableString(text.substring(start, end));
        for (int[] mark : marks) {
            int from = Math.max(mark[0], start), to = Math.min(mark[1], end);
            if (from < to) shown.setSpan(new Marked(), from - start, to - start, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        body.setText(shown);
        progress.setText(String.format(java.util.Locale.getDefault(), "%d / %d", page + 1, pages.size()));
    }

    void jump(int at) {
        showAt(at);
        save(false);
    }

    private void turn(int delta) {
        if (pages.isEmpty()) return;
        int next = page + delta;
        if (next == pages.size()) {
            save(true);
            toast("End of article");
        } else if (next >= 0) { showAt(pages.get(next)); save(false); }
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int k = event.getKeyCode();
        boolean volume = prefs.getBoolean("volumePages", false) && (k == KeyEvent.KEYCODE_VOLUME_UP || k == KeyEvent.KEYCODE_VOLUME_DOWN);
        if (volume || k == KeyEvent.KEYCODE_PAGE_UP || k == KeyEvent.KEYCODE_PAGE_DOWN) {
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0)
                turn(k == KeyEvent.KEYCODE_VOLUME_DOWN || k == KeyEvent.KEYCODE_PAGE_DOWN ? 1 : -1);
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    /** A thicker underline than a link's, where Android lets it be set; no fill, which dithers on e-ink. */
    private final class Marked extends UnderlineSpan {
        @Override public void updateDrawState(TextPaint paint) {
            super.updateDrawState(paint);
            if (Build.VERSION.SDK_INT >= 29) paint.underlineThickness = dp(2);
        }
    }

    private void save(boolean done) {
        float progress = done || page + 1 == pages.size() ? 1f : (float)offset / text.length();
        prefs.edit().putFloat("position:" + file.getName(), progress).apply();
    }
}
