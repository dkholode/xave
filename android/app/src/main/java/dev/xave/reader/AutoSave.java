package dev.xave.reader;

import org.json.JSONObject;

/** Decides, from the capture screen's polled page summary, when a link can save without a tap. */
final class AutoSave {
    enum Step { WAIT, SAVE, SCROLL, PAYWALL }

    // Polls run once a second, so two unchanged polls in a row mean the page has been still for about two seconds.
    private static final int STEADY_POLLS = 2;
    // X loads a thread's next posts only after a scroll reaches them, so a thread gets longer to show more.
    private static final int THREAD_STEADY_POLLS = 3;
    // Before its load event a page can still change without a sign of it, so it must stay still longer.
    private static final int UNLOADED_STEADY_POLLS = 4;
    private static final long TIMEOUT_MS = 20000;
    private static final long THREAD_TIMEOUT_MS = 60000;

    private final long start;
    private final boolean importing;
    private String shape;
    private int steady;
    private boolean thread;
    private boolean loaded;

    AutoSave(long now) { this(now, false); }

    /**
     * importing also scrolls a single post's page until no more of its author's posts load, then saves it. No one is
     * there to check, and a long first post can hide the rest of its thread below the screen.
     */
    AutoSave(long now, boolean importing) {
        start = now;
        this.importing = importing;
    }

    Step next(JSONObject found, long now) {
        boolean article = found.optBoolean("article");
        // Only scrolling loads a whole thread, so a thread scrolls until no more of it loads before it saves. A first post
        // running past the screen can hide the rest of its thread, so it scrolls too, and stays a thread once it has.
        thread = !article && (thread || found.optInt("posts") > 1
            || found.optBoolean("linked") && (importing || found.optBoolean("below")));
        // Saving now would keep only the free part, so you decide whether to sign in first.
        if (found.optBoolean("paywall")) return Step.PAYWALL;
        // A page that capture would refuse is captured once it stays that way as long as a post must stay loaded, so its
        // error shows without waiting for the deadline. A thread isn't still while its last loaded post runs past the
        // screen, since the next post loads only once reached.
        String current = found.optBoolean("refused") ? "refused" : article ? "article " + found.optInt("articleLength")
            : thread ? found.optBoolean("below") ? null : "thread " + found.optInt("posts")
            : found.optBoolean("linked") ? "post" : null;
        // Imports always polled before the load event, and keep one rule throughout.
        boolean complete = importing || found.optBoolean("loaded", true);
        if (complete && !loaded) unsettled();
        loaded = complete;
        steady = current != null && current.equals(shape) ? steady + 1 : 0;
        shape = current;
        if (!loaded) return steady >= UNLOADED_STEADY_POLLS ? Step.SAVE : Step.WAIT;
        // Past the deadline, capture anyway: it saves a page that never settled, or its error says what is missing.
        if (thread) return steady >= THREAD_STEADY_POLLS || now >= start + THREAD_TIMEOUT_MS ? Step.SAVE : Step.SCROLL;
        return steady >= STEADY_POLLS || now >= start + TIMEOUT_MS ? Step.SAVE : Step.WAIT;
    }

    /** The page may still change, so how long it has been still counts from the next poll. */
    void unsettled() { shape = null; }
}
