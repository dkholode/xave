package dev.xave.reader;

import org.json.JSONObject;

/** Decides, from the capture screen's polled page summary, when a link can save without a tap. */
final class AutoSave {
    enum Step { WAIT, SAVE, SCROLL, PAYWALL }

    // Polls run once a second, except while a thread scrolls through posts already loaded, which never counts as still. So
    // two unchanged polls in a row mean the page has been still for about two seconds.
    private static final int STEADY_POLLS = 2;
    // X loads a thread's next posts only after a scroll reaches them, so a thread gets longer to show more.
    private static final int THREAD_STEADY_POLLS = 3;
    private static final int BEFORE_LOAD_STEADY_POLLS = 4;
    private static final long TIMEOUT_MS = 20000;
    private static final long THREAD_TIMEOUT_MS = 60000;
    private static final long THREAD_LIMIT_MS = 180000;
    private static final long LOADING_SIGN_MS = 12000;

    private final long start;
    private long progress;
    private long grown;
    private int most;
    private final boolean importing;
    private String shape;
    private int steady;
    private long counted;
    private boolean thread;
    private boolean loaded;

    AutoSave(long now) { this(now, false); }

    /**
     * importing also scrolls a single post's page until no more of its author's posts load, then saves it. No one is
     * there to check, and a long first post can hide the rest of its thread below the screen.
     */
    AutoSave(long now, boolean importing) {
        start = progress = grown = now;
        this.importing = importing;
    }

    Step next(JSONObject found, long now) {
        boolean article = found.optBoolean("article");
        // Only scrolling loads a whole thread, so a thread scrolls until no more of it loads before it saves. A first post
        // running past the screen can hide the rest of its thread, so it scrolls too, and stays a thread once it has.
        boolean opening = found.optBoolean("opening");
        thread = !article && (thread || opening || found.optInt("posts") > 1
            || found.optBoolean("linked") && (importing || found.optBoolean("below")));
        // Saving now would keep only the free part, so you decide whether to sign in first.
        if (found.optBoolean("paywall")) return Step.PAYWALL;
        if (found.optInt("posts") > most) {
            most = found.optInt("posts");
            grown = now;
            if (thread && found.optBoolean("below")) progress = now;
        }
        if (found.optBoolean("below")) grown = now;
        // A page that capture would refuse is captured once it stays that way as long as a post must stay loaded, so its
        // error shows without waiting for the deadline. A thread isn't still while its last loaded post runs past the
        // screen, since the next post loads only once reached, or while X shows that more is loading.
        String current = found.optBoolean("refused") ? "refused" : article ? "article " + found.optInt("articleLength")
            : thread ? opening || found.optBoolean("below") || found.optBoolean("loading") && now < grown + LOADING_SIGN_MS ? null : "thread " + found.optInt("posts")
            : found.optBoolean("linked") ? "post" : null;
        boolean complete = importing || found.optBoolean("loaded", true);
        if (complete && !loaded) restartCount();
        loaded = complete;
        if (!found.optBoolean("hold")) {
            if (current == null || !current.equals(shape)) { steady = 0; counted = now; }
            else if (!thread || now >= counted + 400) { steady++; counted = now; }
            shape = current;
        }
        if (!loaded) return steady >= BEFORE_LOAD_STEADY_POLLS ? Step.SAVE : Step.WAIT;
        // Past the deadline, capture anyway: it saves a page that never settled, or its error says what is missing.
        if (thread) return steady >= THREAD_STEADY_POLLS || now >= progress + THREAD_TIMEOUT_MS || now >= start + THREAD_LIMIT_MS
            ? Step.SAVE : opening ? Step.WAIT : Step.SCROLL;
        return steady >= STEADY_POLLS || now >= start + TIMEOUT_MS ? Step.SAVE : Step.WAIT;
    }

    void restartCount() { shape = null; }
}
