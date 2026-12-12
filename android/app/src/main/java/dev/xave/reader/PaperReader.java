package dev.xave.reader;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.text.Layout;
import android.text.SpannableString;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.style.BackgroundColorSpan;
import android.text.style.UnderlineSpan;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import org.json.JSONObject;

final class PaperReader extends Dialog {
    // A save may wait behind a restore. Closing and reopening the reader must queue the next read after it.
    private static final Executor noteWorker = Executors.newSingleThreadExecutor();
    private final MainActivity activity;
    private final SharedPreferences prefs;
    private final File file;
    private final String text;
    private final TextView body, progress, audio;
    private final LinearLayout top, bottom;
    private final List<Integer> pages = new ArrayList<>();
    private List<JSONObject> notes = new ArrayList<>();
    private final boolean dark;
    private int page, offset, width, height;
    private long pageStarted;
    private boolean hidden;
    private final Runnable nextArticle;

    // Layout's constants work on Android 8. The equivalent LineBreaker constants need Android 10.
    @android.annotation.SuppressLint("WrongConstant")
    PaperReader(MainActivity activity, File file, String text, int start, boolean dark, int zoom, Runnable nextArticle) {
        super(activity, android.R.style.Theme_Material_NoActionBar_Fullscreen);
        this.activity = activity;
        this.file = file;
        this.text = text;
        this.dark = dark;
        this.nextArticle = nextArticle;
        prefs = activity.getPreferences(0);
        offset = Math.max(0, Math.min(start, text.length() - 1));
        loadNotes(null, false);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().setBackgroundDrawable(new ColorDrawable(dark ? Color.BLACK : Color.WHITE));
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(15), dp(8), dp(15), dp(8));
        top = row(root);
        control(top, "Close", this::dismiss);
        audio = control(top, file.getName().equals(Narration.playing) ? "Pause" : "Listen", this::listen);
        control(top, "Notes", this::notes);
        control(top, "Options", this::options);
        body = new TextView(activity) {
            @Override public boolean dispatchTouchEvent(MotionEvent event) {
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN) touchX = event.getX();
                if (event.getActionMasked() == MotionEvent.ACTION_CANCEL) touchX = Float.NaN;
                return super.dispatchTouchEvent(event);
            }

            @Override public boolean performClick() {
                if (Float.isNaN(touchX)) touchX = getWidth() / 2f;
                boolean handled = super.performClick();
                touchX = Float.NaN;
                return handled;
            }
        };
        body.setTypeface(Typeface.SERIF);
        body.setTextColor(dark ? Color.WHITE : Color.BLACK);
        body.setTextSize(prefs.getFloat("paperSize", 19f * zoom / 100));
        body.setLineSpacing(0, 1.26f);
        body.setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE);
        body.setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE);
        body.setIncludeFontPadding(false);
        body.setTextIsSelectable(true);
        root.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
        bottom = row(root);
        control(bottom, "Previous", () -> turn(-1));
        progress = control(bottom, "", this::mark);
        progress.setContentDescription("Highlight selected text or current sentence");
        control(bottom, "Next", () -> turn(1));
        body.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> {
            if (width != r-l || height != b-t) { width = r-l; height = b-t; paginate(); }
        });
        body.setOnClickListener(v -> {
            if (body.hasSelection()) return;
            float x = touchX / Math.max(1, width);
            if (x > .33f && x < .67f) fullScreen(!hidden);
            else turn((x < .33f) == prefs.getBoolean("reverseTaps", false) ? 1 : -1);
        });
        setContentView(root);
        // Otherwise selectable text uses the first page turn to acquire focus.
        body.requestFocus();
    }

    private float touchX = Float.NaN;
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
        view.setOnClickListener(v -> action.run());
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
            "Highlight or add a note", "Full screen", reversed ? "Tap right to go forward" : "Tap left to go forward",
            "Smaller text", "Larger text"}, (dialog, which) -> {
                if (which == 0) mark();
                else if (which == 1) fullScreen(true);
                else if (which == 2) prefs.edit().putBoolean("reverseTaps", !reversed).apply();
                else {
                    float size = body.getTextSize() / getContext().getResources().getDisplayMetrics().scaledDensity;
                    float next = Math.max(12, Math.min(40, size + (which == 3 ? -2 : 2)));
                    prefs.edit().putFloat("paperSize", next).apply();
                    body.setTextSize(next);
                    paginate();
                }
            }).show();
    }

    // Lay out once at the actual column width. A page break always falls at a complete line.
    private void paginate() {
        if (width < 1 || height < 1) return;
        StaticLayout layout = StaticLayout.Builder.obtain(text, 0, text.length(), new TextPaint(body.getPaint()), width)
            .setIncludePad(false).setLineSpacing(0, 1.26f).build();
        pages.clear();
        int first = 0;
        for (int i = 0; i < layout.getLineCount(); i++) {
            if (i > first && layout.getLineBottom(i) - layout.getLineTop(first) > height) first = i;
            if (first == i && layout.getLineStart(i) < text.length()) pages.add(layout.getLineStart(i));
        }
        showAt(offset);
    }

    private void showAt(int at) {
        if (pages.isEmpty()) return;
        pageStarted = android.os.SystemClock.elapsedRealtime();
        offset = Math.min(at, text.length() - 1);
        int index = java.util.Collections.binarySearch(pages, offset);
        page = index >= 0 ? index : Math.max(0, -index - 2);
        int start = pages.get(page), end = page + 1 < pages.size() ? pages.get(page + 1) : text.length();
        SpannableString shown = new SpannableString(text.substring(start, end));
        for (JSONObject note : notes) {
            String quote = note.optString("quote");
            int pos = Passages.locate(text, quote, note.optInt("at"));
            if (pos < 0 || pos >= end || pos + quote.length() <= start) continue;
            shown.setSpan(new UnderlineSpan(), Math.max(0, pos - start), Math.min(end, pos + quote.length()) - start, 0);
        }
        if (file.getName().equals(Narration.playing)) shown.setSpan(new BackgroundColorSpan(dark ? 0xff444444 : 0xffdddddd),
            offset - start, Math.min(end, Passages.end(text, offset)) - start, 0);
        body.setText(shown);
        progress.setText(String.format(java.util.Locale.getDefault(), "%d / %d", page + 1, pages.size()));
    }

    private void turn(int delta) {
        if (pages.isEmpty()) return;
        if (file.getName().equals(Narration.playing)) Narration.pause(activity);
        else if (delta > 0 && pageStarted > 0 && offset == pages.get(page)) {
            int pace = prefs.getInt("readingPace", ReadingSession.WORDS_PER_MINUTE);
            int nextPace = ReadingSession.pace(pace, ReadingSession.count(body.getText().toString()),
                android.os.SystemClock.elapsedRealtime() - pageStarted);
            if (nextPace != pace) prefs.edit().putInt("readingPace", nextPace).apply();
            pageStarted = 0;
        }
        int next = page + delta;
        if (next == pages.size()) {
            save(true);
            if (nextArticle != null) { dismiss(); nextArticle.run(); }
            else toast("End of article");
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

    private void listen() {
        if (file.getName().equals(Narration.playing)) Narration.pause(activity);
        else if (!pages.isEmpty()) Narration.play(activity, file, Passages.speechStart(text, offset, pages.get(page)));
    }

    int offset() { return offset; }

    void refresh(float position) {
        loadNotes(null, false);
        if (position > 0) showAt(Math.round(position * text.length()));
    }

    private void notes() {
        if (notes.isEmpty()) { toast("Select text, then tap the page number to add a note."); return; }
        List<JSONObject> shown = notes;
        String[] titles = new String[shown.size()];
        for (int i = 0; i < shown.size(); i++) {
            JSONObject n = shown.get(i);
            titles[i] = n.optString("quote") + (n.optString("note").isEmpty() ? "" : "\n" + n.optString("note"));
        }
        new AlertDialog.Builder(activity).setTitle("Highlights").setItems(titles, (dialog, i) -> {
            JSONObject note = shown.get(i);
            int at = Passages.locate(text, note.optString("quote"), note.optInt("at"));
            if (at >= 0) {
                if (file.getName().equals(Narration.playing)) Narration.pause(activity);
                showAt(at);
                save(false);
            }
            edit(note, i);
        }).show();
    }

    private void mark() {
        int start = page < pages.size() ? pages.get(page) : 0;
        int a = body.getSelectionStart(), b = body.getSelectionEnd();
        int from = a < 0 || a == b ? Passages.sentence(text, offset) : start + Math.min(a, b);
        int to = a < 0 || a == b ? Passages.end(text, from) : start + Math.max(a, b);
        if (to <= from) return;
        try { edit(new JSONObject().put("quote", text.substring(from, to)).put("at", from), -1); }
        catch (Exception e) { toast("Couldn't select that text."); }
    }

    private void edit(JSONObject mark, int index) {
        EditText note = new EditText(activity);
        note.setHint("Add a note");
        note.setText(mark.optString("note"));
        AlertDialog.Builder dialog = new AlertDialog.Builder(activity).setTitle("Highlight").setMessage(mark.optString("quote"))
            .setView(note).setNegativeButton("Close", null).setPositiveButton("Save", (d,w) -> {
                try {
                    JSONObject update = new JSONObject(mark.toString()).put("note", note.getText().toString());
                    loadNotes(update, false);
                } catch (Exception e) { toast("Couldn't save the highlight."); }
            });
        if (index >= 0) dialog.setNeutralButton("Remove", (d,w) -> loadNotes(mark, true));
        dialog.show();
    }

    private void loadNotes(JSONObject change, boolean remove) {
        noteWorker.execute(() -> {
            if (change != null) {
                try { ReadingNotes.change(file, change, remove); }
                catch (Exception e) {
                    activity.runOnUiThread(() -> toast("Couldn't save highlights."));
                    return;
                }
                SyncController.publish(activity);
            }
            try {
                List<JSONObject> saved = ReadingNotes.read(file);
                activity.runOnUiThread(() -> {
                    if (!isShowing() || activity.isDestroyed()) return;
                    notes = saved;
                    showAt(offset);
                });
            } catch (Exception e) {
                activity.runOnUiThread(() -> { if (isShowing()) toast("Couldn't open highlights."); });
            }
        });
    }

    private void save(boolean done) {
        float progress = done || page + 1 == pages.size() ? 1f : (float)offset / text.length();
        prefs.edit().putFloat("position:" + file.getName(), progress).apply();
    }

    void changed(int at, boolean playing) {
        audio.setText(playing ? "Pause" : "Listen");
        showAt(playing ? at : offset);
        pageStarted = 0;
    }
}
