package dev.xave.reader;

import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class ReaderDocument {
    // capture.js titles every thread capture this way, so it identifies threads in old and new saves alike.
    static final Pattern THREAD_TITLE = Pattern.compile("@([A-Za-z0-9_]{1,15}) · (\\d+) posts?");
    // Raised when summary() changes what a library row shows, so rows cached by an older version are rebuilt.
    static final int SUMMARY_VERSION = 3;
    /** The image formats a save can hold, by file extension. */
    static final String IMAGE_TYPES = "png|jpg|gif|webp|avif|svg";
    private static final Pattern IMAGE_FILE = Pattern.compile("\\d{1,3}\\.(" + IMAGE_TYPES + ")");
    private static final Pattern CLIP_FILE = Pattern.compile("\\d{1,3}\\.mp4");
    private static final Pattern PLACEHOLDER = Pattern.compile("\\[(.+)\\]", Pattern.DOTALL);
    private static final Pattern STATUS_PATH = Pattern.compile("/(?:[^/]+|i/web)/status(?:es)?/(\\d+)");
    private static final Pattern ARTICLE_PATH = Pattern.compile("/(?:i|[^/]+)/article/(\\d+)");
    private static final Pattern ADDRESS = Pattern.compile("([^:/?#]+://[^/?#]*)([^?#]*)(.*)");
    private static final String BARE_PERCENT = "%(?![0-9A-Fa-f]{2})";
    private static final Pattern SHARED_LINK = Pattern.compile("https?://(?:(?!\\]\\(|\\)\\[)[^\\s<>`])+", Pattern.CASE_INSENSITIVE);
    // Shares of one post carry different tracking values. Only names no site uses to pick a page are dropped.
    private static final Pattern TRACKING_PARAM = Pattern.compile("utm_.*|fbclid|gclid|dclid|gbraid|wbraid|msclkid|igshid|mc_cid|mc_eid|_hsenc|_hsmi|mkt_tok");
    // Ghost adds the linking site to every link that leaves it, as ref=example.org. Other values can name a page, such as a branch.
    private static final Pattern REFERRER = Pattern.compile("ref=[a-z0-9-]+(\\.[a-z0-9-]+)*\\.[a-z]{2,}", Pattern.CASE_INSENSITIVE);
    private static final Pattern SUBSTACK_POST = Pattern.compile("/p/[^/]+/?");
    // Marks a query as Substack's own, since a publication can have its own domain and other sites name posts /p/<slug> too.
    private static final Pattern SUBSTACK_QUERY = Pattern.compile("(?:.*&)?(?:(?:publication_id|isFreemail|triedRedirect|showWelcomeOnShare)=|utm_campaign=post(?:&|$)).*");
    private static final Pattern SUBSTACK_PARAM = Pattern.compile("r|publication_id|post_id|isFreemail|triedRedirect|token|showWelcomeOnShare");
    private static final Pattern SUBSTACK_APP_PATH = Pattern.compile("/pub/([A-Za-z0-9-]+)(/p/[^/]+)/?");
    private static final Pattern MEDIUM_PARAM = Pattern.compile("source|sk");

    /** Reading styles shared by the screen, print, and exported files. */
    private static final String STYLE = ""
        + "body{color:#000;background:#fff;font:21px/1.55 Georgia,serif;margin:14px 16px;overflow-wrap:anywhere}"
        + "h1{font-size:1.25em;line-height:1.25;margin:0 0 6px}"
        + "h2{font-size:1.15em}"
        + "h3,h4,h5,h6{font-size:1.05em}"
        + "p{white-space:pre-wrap;margin:.8em 0}"
        + "h2,h3,h4,h5,h6{break-after:avoid}"
        + "img,video{max-width:100%;height:auto}"
        + "figure>a{display:block}"
        + "@media screen{img[style]{filter:brightness(var(--lift))}}"
        + "pre{white-space:pre-wrap;font-size:.8em;border:1px solid;padding:10px}"
        + "figcaption{font:15px/1.5 sans-serif}"
        + ".byline{font:15px/1.4 sans-serif;opacity:.65;margin:0 0 22px}"
        + ".byline a{color:inherit}"
        + ".post-meta{font:14px/1.4 sans-serif;margin:0 0 6px;break-after:avoid}"
        + ".post-meta a{display:flex;justify-content:space-between;color:inherit;text-decoration:none;opacity:.6}"
        + ".note{font:15px/1.4 sans-serif;white-space:normal;border:1px solid;border-radius:8px;padding:8px 12px}"
        + ".pending{box-sizing:border-box;max-width:100%;display:flex;align-items:center;justify-content:center;font:15px/1.4 sans-serif;border:1px dashed;border-radius:8px;opacity:.6}"
        + "ul,ol{padding-left:1.4em;margin:.8em 0}li{margin:.4em 0;white-space:pre-wrap}"
        + "blockquote{border-left:3px solid;margin:1em 0;padding-left:14px;white-space:pre-wrap}"
        + "a{color:#000;text-decoration:underline}"
        + "hr{border:0;border-top:1px solid #000;opacity:.3;margin:24px 0}"
        + "figure{margin:16px 0}"
        // A table wider than the page scrolls sideways in its box, so its columns keep whole words.
        + ".table{overflow-x:auto;margin:1em 0}table{border-collapse:collapse;font-size:.85em}"
        + "caption{font:15px/1.5 sans-serif;text-align:left;padding-bottom:4px}"
        + "th,td{border:1px solid;padding:4px 8px;text-align:left;vertical-align:top;white-space:pre-line;overflow-wrap:normal}"
        // Print has no sideways scroll, so a wide table breaks words to fit the page instead of losing columns.
        + "@media print{.table{overflow:visible}th,td{overflow-wrap:anywhere;padding:2px 4px}}"
        + ".print-info{font:11px/1.4 sans-serif;margin-top:32px}";

    /** Highlights in the reader, never in exports. Underlined rather than shaded, since e-ink shows a tint as muddy grey. */
    private static final String MARKS = "mark{background:none;color:inherit;text-decoration:underline;text-decoration-thickness:2px;text-underline-offset:3px}"
        + "figure.marked{border-left:3px solid currentColor;padding-left:10px}";

    /**
     * A stored image as the page shows it. lift above 1 brightens it on screen, never in print. still, when set, is the
     * address of an animated image's first frame, shown in its place so an e-ink screen stays still until the reader taps it.
     */
    static final class Picture {
        final String src, still;
        final int width, height;
        final float lift;

        Picture(String src, int width, int height, float lift) {
            this(src, width, height, lift, null);
        }

        Picture(String src, int width, int height, float lift, String still) {
            this.src = src; this.width = width; this.height = height; this.lift = lift; this.still = still;
        }
    }

    private static boolean genericTitle(String title) {
        return title == null || title.trim().isEmpty() || title.trim().matches("(?i)(conversation|post|article|home|x|twitter)(\\s*[/|]\\s*(x|twitter))?");
    }

    /**
     * Whether a page saved from a post's link can stand in for the post: an article, not a PDF, or a repository,
     * discussion or video that capture.js saves as a site page.
     */
    static boolean article(String source) {
        URI uri;
        try { uri = uri(source); } catch (IllegalArgumentException e) { return false; }
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT).replaceFirst("^(www|old|m)\\.", "");
        String path = uri.getPath() == null ? "" : uri.getPath().toLowerCase(Locale.ROOT);
        return capturable(source) && !path.endsWith(".pdf") && !(host.equals("arxiv.org") && path.startsWith("/pdf/"))
            && !host.matches("github\\.com|reddit\\.com|news\\.ycombinator\\.com|youtube\\.com");
    }

    static boolean xHost(String host) {
        return host != null && host.matches("(?i)(.*\\.)?(x|twitter)\\.com");
    }

    /** X sometimes names an Article's page "Conversation"; the first line after the author's handle reads better. */
    static String savedTitle(JSONObject document) {
        String title = document.optString("title").trim();
        if (!genericTitle(title)) {
            return title;
        } else {
            JSONArray blocks = document.optJSONArray("blocks");
            boolean sawHandle = false;
            if (blocks != null) {
                for(int i = 0; i < Math.min(12, blocks.length()); ++i) {
                    JSONObject block = blocks.optJSONObject(i);
                    if (block != null && "text".equals(block.optString("kind"))) {
                        String text = block.optString("text").replaceAll("\\s+", " ").trim();
                        if (text.matches("@[A-Za-z0-9_]{1,15}")) {
                            sawHandle = true;
                        } else if (sawHandle && text.length() >= 12 && !genericTitle(text)) {
                            return text.length() > 160 ? text.substring(0, 157) + "…" : text;
                        }
                    }
                }
            }

            return title.isEmpty() ? "Saved article" : title;
        }
    }

    /**
     * Library row text: the first post of a thread, or the title of an article, with who it's by and its read time, plus
     * the source link and the posts the article stands in for, so a new link can find its saved copy. A thread shows a
     * read time only past a minute. A Substack or Medium blog goes by its name, without the platform's domain, so the row
     * fits one line.
     */
    static JSONObject summary(JSONObject document) throws JSONException {
        int minutes = readMinutes(document);
        Matcher thread = THREAD_TITLE.matcher(document.optString("title"));
        if (thread.matches()) {
            String detail = thread.group() + (minutes > 1 ? " · " + minutes + " min" : "");
            return new JSONObject().put("title", firstPost(document)).put("detail", detail).put("source", document.optString("source"))
                .put("version", SUMMARY_VERSION);
        }
        String author = rowAuthor(document.optString("source"));
        String time = minutes > 0 ? minutes + " min" : "";
        String detail = author.isEmpty() || time.isEmpty() ? author + time : author + " · " + time;
        JSONObject summary = new JSONObject().put("title", document.optString("title")).put("detail", detail).put("source", document.optString("source"))
            .put("version", SUMMARY_VERSION);
        String link = document.optString("linkedFrom");
        if (capturable(link) && "t.co".equalsIgnoreCase(uri(link).getHost())) summary.put("linkedFrom", link);
        JSONArray posts = document.optJSONArray("fromPosts");
        if (posts != null) summary.put("fromPosts", posts);
        return summary;
    }

    private static String rowAuthor(String source) {
        return author(source).replaceFirst("(?<=.)\\.(substack|medium)\\.com$", "");
    }

    /**
     * What search matches in a library row besides its title: who it's by, and a thread's post count, without the read
     * time every row ends in. Search reads rows as cached, and one cached by an older summary() can still name a type or
     * read time the row no longer shows, so its article goes by its source instead, or, cached before rows kept their
     * source, by its detail without them.
     */
    static String searchableDetail(JSONObject summary) {
        String detail = summary.optString("detail");
        Matcher thread = THREAD_TITLE.matcher(detail);
        if (thread.lookingAt()) return thread.group();
        if (currentSummary(summary)) return detail.replaceFirst("(^| · )\\d+ min$", "");
        return summary.has("source") ? rowAuthor(summary.optString("source")) : detail.replaceFirst("(^| · )Article( · \\d+ min read)?$", "");
    }

    /** Whether a cached library row was built by this version of summary(), so an older one is rebuilt from its item. */
    static boolean currentSummary(JSONObject summary) {
        return summary != null && summary.optInt("version") == SUMMARY_VERSION;
    }

    /**
     * The read time the publisher states, or else one estimated from the saved text at 200 words a minute, or 500
     * characters of Chinese or Japanese. A save with no text has none.
     */
    static int readMinutes(JSONObject document) {
        int stated = document.optInt("readMinutes");
        if (stated > 0) return stated;
        double words = words(Passages.text(document));
        // Passages repeats a table's cells after its text, which already holds them.
        JSONArray blocks = document.optJSONArray("blocks");
        for (int i = 0; blocks != null && i < blocks.length(); i++) {
            JSONObject block = blocks.optJSONObject(i);
            JSONArray rows = block == null || plainText(block).trim().isEmpty() ? null : block.optJSONArray("rows");
            for (int r = 0; rows != null && r < rows.length(); r++) {
                JSONArray row = rows.optJSONArray(r);
                for (int c = 0; row != null && c < row.length(); c++) {
                    JSONObject cell = row.optJSONObject(c);
                    if (cell != null) words -= words(plainText(cell));
                }
            }
        }
        return words <= 0 ? 0 : (int) Math.max(1, Math.round(words / 200));
    }

    private static double words(String text) {
        int words = 0, characters = 0;
        boolean counted = false;
        // One pass over the characters, since a pattern run on every word took most of the time of saving a long article.
        for (int i = 0, c; i < text.length(); i += Character.charCount(c)) {
            c = text.codePointAt(i);
            if (Character.isWhitespace(c) || Character.isSpaceChar(c)) counted = false;
            else if (unspaced(c)) characters++;
            else if (!counted && (Character.isLetterOrDigit(c) || Character.getType(c) == Character.LETTER_NUMBER
                || Character.getType(c) == Character.OTHER_NUMBER)) {
                counted = true;
                words++;
            }
        }
        return words + characters / 2.5;
    }

    /** Chinese and Japanese write no spaces between words, so their characters count on their own. */
    private static boolean unspaced(int c) {
        // The first Han character. Looking up a script is slow, and most text is below it.
        if (c < 0x2E80) return false;
        Character.UnicodeScript script = Character.UnicodeScript.of(c);
        return script == Character.UnicodeScript.HAN || script == Character.UnicodeScript.HIRAGANA || script == Character.UnicodeScript.KATAKANA;
    }

    /**
     * The post keys a library row answers to: its source and the posts its article stands in for, plus, with shortLink,
     * the t.co link that opened it from a post.
     */
    static Set<String> keys(JSONObject summary, boolean shortLink) {
        Set<String> keys = new LinkedHashSet<>();
        keys.add(postKey(summary.optString("source")));
        JSONArray posts = summary.optJSONArray("fromPosts");
        for (int i = 0; posts != null && i < posts.length(); i++) keys.add(postKey(posts.optString(i)));
        if (shortLink && summary.has("linkedFrom")) keys.add(postKey(summary.optString("linkedFrom")));
        keys.remove(null);
        return keys;
    }

    /** Has article stand in for post, so a link to the post finds it. Returns whether that changed article. */
    static boolean addFromPost(JSONObject article, String post) throws JSONException {
        JSONArray posts = article.optJSONArray("fromPosts");
        if (posts == null) article.put("fromPosts", posts = new JSONArray());
        for (int i = 0; i < posts.length(); i++) if (Objects.equals(postKey(posts.optString(i)), postKey(post))) return false;
        posts.put(post);
        return true;
    }

    static boolean givesWay(JSONObject post) { return readMinutes(post) <= 1; }

    /**
     * Whether a post gives way to the articles it links to once its links have been tried: it does when it's short and
     * one of linked, the summaries of the items its links led to, stands in for it. Only Xave records that, and only on
     * an article, never a PDF.
     */
    static boolean replacedByArticles(JSONObject post, List<JSONObject> linked) {
        if (!givesWay(post)) return false;
        String key = postKey(post.optString("source"));
        for (JSONObject summary : linked) {
            JSONArray posts = summary.optJSONArray("fromPosts");
            for (int i = 0; key != null && posts != null && i < posts.length(); i++) if (key.equals(postKey(posts.optString(i)))) return true;
        }
        return false;
    }

    /** The confirmation shown once a capture is saved, such as "Saved 6 posts by @demo_dev", plus a count of images whose download failed. */
    static String savedMessage(JSONObject document) {
        String message = whatSaved(document);
        int missing = imagesNotSaved(document);
        return missing == 0 ? message : message + " · " + missing + (missing == 1 ? " image" : " images") + " not saved";
    }

    /** The confirmation shown while a saved capture's images still download, with finished of count done once they start. */
    static String savingMessage(JSONObject document, int finished, int count) {
        return whatSaved(document) + " · Saving images" + (count > 0 ? " " + finished + "/" + count : "…");
    }

    /**
     * The words around the first place query appears in the saved text, or null. A library row shows them under a match
     * that its title doesn't explain. Image descriptions and post dates don't count, since the reader's Find can't reach
     * them: it shows dates formatted.
     */
    static String findText(JSONObject document, String query) {
        return findText(searchable(document), query);
    }

    /** The text findText looks through, a string for each block that has any. */
    static List<String> searchable(JSONObject document) {
        List<String> texts = new ArrayList<>();
        JSONArray blocks = document.optJSONArray("blocks");
        for (int i = 0; blocks != null && i < blocks.length(); i++) {
            JSONObject block = blocks.optJSONObject(i);
            if (block == null || "image".equals(block.optString("kind")) || "link".equals(block.optString("kind"))) continue;
            String quote = quotation(document, block);
            String text = oneLine(quote.isEmpty() ? plainText(block) : quote);
            if (!text.isEmpty()) texts.add(text);
        }
        return texts;
    }

    /** text with each run of whitespace as one space. A regex takes seconds to do this to a whole library. */
    private static String oneLine(String text) {
        StringBuilder line = new StringBuilder(text.length());
        boolean gap = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isWhitespace(c)) { gap = true; continue; }
            if (gap && line.length() > 0) line.append(' ');
            gap = false;
            line.append(c);
        }
        return line.toString();
    }

    static String findText(List<String> texts, String query) {
        String q = query.trim();
        if (q.isEmpty()) return null;
        String ascii = q.chars().allMatch(c -> c < 0x80) ? q.toLowerCase(Locale.ROOT) : null;
        Pattern words = null;
        for (String text : texts) {
            int at = ascii == null ? UNSURE : indexOf(text, ascii), after = at + q.length();
            if (at == UNSURE) {
                if (words == null) words = Pattern.compile(Pattern.quote(q), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
                Matcher found = words.matcher(text);
                at = found.find() ? found.start() : -1;
                after = at < 0 ? -1 : found.end();
            }
            if (at < 0) continue;
            if (text.length() <= 120) return text;
            int start = Math.max(0, at - 40), end = Math.min(text.length(), after + 70);
            int space = text.indexOf(' ', start);
            if (start > 0 && space >= 0 && space < at) start = space + 1;
            space = text.lastIndexOf(' ', end);
            if (end < text.length() && space > after) end = space;
            return (start > 0 ? "…" : "") + text.substring(start, end) + (end < text.length() ? "…" : "");
        }
        return null;
    }

    private static final int UNSURE = -2;
    // The only characters that ignoring case can match to ASCII ones, such as ß to ss, the Kelvin sign to k, and ﬁ to fi.
    private static final String LIKE_ASCII = "\u00DF\u0130\u0131\u0149\u017F\u01F0\u1E96\u1E97\u1E98\u1E99\u1E9A\u1E9E\u212A"
        + "\uFB00\uFB01\uFB02\uFB03\uFB04\uFB05\uFB06";

    /**
     * Where text first holds query, lower-case ASCII, in either case, or -1. UNSURE when a character before that could
     * match ASCII, since what it matches is up to the regex. A regex alone takes ten times as long over a whole library.
     */
    private static int indexOf(String text, String query) {
        char first = query.charAt(0);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= 0x80) {
                if (LIKE_ASCII.indexOf(c) >= 0) return UNSURE;
            } else if (lower(c) == first && i + query.length() <= text.length()) {
                int n = 1;
                while (n < query.length() && lower(text.charAt(i + n)) == query.charAt(n)) n++;
                if (n == query.length()) return i;
            }
        }
        return -1;
    }

    private static char lower(char c) { return c >= 'A' && c <= 'Z' ? (char) (c + 32) : c; }

    static String plainText(JSONObject block) {
        JSONArray runs = block.optJSONArray("runs");
        if (runs == null || runs.length() == 0) return block.optString("text");
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < runs.length(); i++) {
            JSONObject run = runs.optJSONObject(i);
            if (run != null) text.append(run.optString("text"));
        }
        return text.toString();
    }

    /** A link as a tip or offer shows it: without https://, www., or the query, which on X only tracks the share. */
    static String shortLink(String link) {
        return link.replaceFirst("^https://(www\\.)?", "").replaceFirst("\\?.*$", "");
    }

    /** An edit near the end of a finished article stays unread even above the completion threshold. */
    static String readState(Float position, boolean updated) {
        if (updated) return "Updated";
        if (position == null || position < 0.01f) return "New";
        if (position >= 0.98f) return "Read";
        return Math.round(position * 100) + "%";
    }

    /** The confirmation without its image count, which reads only the title and source, never the blocks. */
    static String whatSaved(JSONObject document) {
        Matcher thread = THREAD_TITLE.matcher(document.optString("title"));
        if (thread.matches()) return "Saved " + thread.group(2) + (thread.group(2).equals("1") ? " post" : " posts") + " by @" + thread.group(1);
        String source = document.optString("source"), handle = handle(source), site = site(source);
        return !site.isEmpty() ? "Saved article from " + site : handle.isEmpty() ? "Saved X Article" : "Saved X Article by @" + handle;
    }

    /** Posts in a thread capture, read from its title; 0 for an Article, even one titled like a thread. */
    static int postCount(JSONObject document) {
        Matcher thread = THREAD_TITLE.matcher(document.optString("title"));
        try { return thread.matches() ? Integer.parseInt(thread.group(2)) : 0; }
        catch (NumberFormatException tooLarge) { return 0; }
    }

    /**
     * The web pages off X that a thread's posts link to, in order, each with the longest text that links there, so Xave
     * can save the articles among them. X wraps them in t.co links, which lead to the page. Articles link to
     * their sources, so they lead to none, even a blog post titled like a thread.
     */
    static Map<String, String> linkedPages(JSONObject document) {
        Map<String, String> pages = new LinkedHashMap<>();
        String key = postKey(document.optString("source"));
        boolean thread = postCount(document) > 0 && key != null && key.startsWith("status:");
        JSONArray blocks = thread ? document.optJSONArray("blocks") : null;
        for (int i = 0; blocks != null && i < blocks.length(); ++i) {
            JSONObject block = blocks.optJSONObject(i);
            JSONArray runs = block == null ? null : block.optJSONArray("runs");
            for (int j = 0; runs != null && j < runs.length(); ++j) {
                JSONObject run = runs.optJSONObject(j);
                String url = run == null ? "" : run.optString("url"), text = run == null ? "" : run.optString("text").trim();
                if (!capturable(url) || xHost(uri(url).getHost())) continue;
                if (!pages.containsKey(url) || text.length() > pages.get(url).length()) pages.put(url, text);
            }
        }
        return pages;
    }

    /** Image blocks in a capture, whether or not their files downloaded. */
    static int imageCount(JSONObject document) {
        JSONArray blocks = document.optJSONArray("blocks");
        int count = 0;
        for (int i = 0; blocks != null && i < blocks.length(); ++i) {
            JSONObject block = blocks.optJSONObject(i);
            if (block != null && "image".equals(block.optString("kind"))) ++count;
        }
        return count;
    }

    /**
     * Images in fresh to hold against those in saved. A quote's or an aside's picture counts only when saved has it too,
     * besides those fresh shows elsewhere, so one that older captures left out can't stand in for one that is gone.
     */
    static int imageCount(JSONObject fresh, JSONObject saved) {
        List<String> had = new ArrayList<>();
        JSONArray before = saved.optJSONArray("blocks"), after = fresh.optJSONArray("blocks");
        for (int i = 0; before != null && i < before.length(); ++i) {
            JSONObject block = before.optJSONObject(i);
            if (block != null && "image".equals(block.optString("kind"))) had.add(imageKey(block));
        }
        List<String> extra = new ArrayList<>();
        int count = 0;
        for (int i = 0; after != null && i < after.length(); ++i) {
            JSONObject block = after.optJSONObject(i);
            if (block == null || !"image".equals(block.optString("kind"))) continue;
            if (block.optBoolean("ofQuote") || block.optBoolean("aside")) { extra.add(imageKey(block)); continue; }
            had.remove(imageKey(block));
            ++count;
        }
        for (String key : extra) {
            // One at a new address is still that image.
            String file = fileName(key), old = had.contains(key) || file.isEmpty() ? key
                : had.stream().filter(other -> fileName(other).equals(file)).findFirst().orElse(key);
            if (had.remove(old)) ++count;
        }
        return count;
    }

    /** What tells an image apart from the others. An inline one loses its address once saved, so only its place among them does. */
    static String imageKey(JSONObject block) {
        String url = block.optString("url");
        return url.isEmpty() || url.startsWith("data:") ? block.optBoolean("aside") ? "aside" : "" : imageKey(url);
    }

    /** The last part of an image's address, which stays when a site signs or serves the image anew. */
    static String fileName(String url) {
        String path = url.replaceFirst("[?#].*", "");
        return webUrl(url) ? path.substring(path.lastIndexOf('/') + 1) : "";
    }

    /** An image's address without the size X names in it, since a capture can ask for another size than an older one did. */
    static String imageKey(String url) {
        return url.startsWith("https://pbs.twimg.com/media/") ? url.replaceAll("([?&]name=)[^&#]*", "$1") : url;
    }

    /** Image blocks without a stored file, which means their download failed. */
    private static int imagesNotSaved(JSONObject document) {
        JSONArray blocks = document.optJSONArray("blocks");
        int count = 0;
        for (int i = 0; blocks != null && i < blocks.length(); ++i) {
            JSONObject block = blocks.optJSONObject(i);
            if (block != null && "image".equals(block.optString("kind")) && !imageFile(block.optString("file"))) ++count;
        }
        return count;
    }

    private static String firstPost(JSONObject document) {
        JSONArray blocks = document.optJSONArray("blocks");
        for (int i = 0; blocks != null && i < blocks.length(); ++i) {
            JSONObject block = blocks.optJSONObject(i);
            if (block == null || !"text".equals(block.optString("kind"))) continue;
            String text = block.optString("text").replaceAll("\\s+", " ").trim();
            if (!text.isEmpty() && !PLACEHOLDER.matcher(text).matches()) {
                return text.length() > 160 ? text.substring(0, 157) + "…" : text;
            }
        }
        return document.optString("title");
    }

    /** The account in an x.com/handle/status/... link, or empty for share links. */
    private static String handle(String source) {
        try {
            URI uri = uri(source);
            String[] path = uri.getPath().split("/");
            if (xHost(uri.getHost()) && path.length > 1 && path[1].matches("[A-Za-z0-9_]{1,15}") && !path[1].equals("i")) {
                return path[1];
            }
        } catch (Exception ignored) {
        }
        return "";
    }

    /** A non-X link's host without www, or empty for X and links that don't parse. */
    private static String site(String source) {
        try {
            String host = uri(source).getHost();
            return host == null || xHost(host) ? "" : host.toLowerCase(Locale.ROOT).replaceFirst("^www\\.", "");
        } catch (Exception ignored) {
            return "";
        }
    }

    /** Who a saved Article is by: @handle on X, the site elsewhere, or empty. */
    private static String author(String source) {
        String handle = handle(source);
        return handle.isEmpty() ? site(source) : "@" + handle;
    }

    /** X gives ISO times on signed-in pages and display text on anonymous ones; only the former needs formatting. */
    private static String postDate(String text) {
        try {
            return DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).format(Instant.parse(text).atZone(ZoneId.systemDefault()));
        } catch (DateTimeParseException ignored) {
            return text;
        }
    }

    static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;");
    }

    static URI uri(String url) {
        try {
            return new URI(url);
        } catch (URISyntaxException refused) {
            Matcher parts = ADDRESS.matcher(url);
            if (!parts.matches()) throw new IllegalArgumentException(refused);
            return URI.create(parts.group(1) + escaped(parts.group(2), "[|^`{}\\[\\]]|" + BARE_PERCENT) + escaped(parts.group(3), "[|^`{}]|" + BARE_PERCENT));
        }
    }

    private static String escaped(String part, String refused) {
        Matcher match = Pattern.compile(refused).matcher(part);
        StringBuffer out = new StringBuffer();
        while (match.find()) match.appendReplacement(out, String.format("%%%02X", (int)match.group().charAt(0)));
        return match.appendTail(out).toString();
    }

    static boolean webUrl(String url) {
        try {
            URI uri = uri(url);
            return ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme())) && uri.getHost() != null && uri.getUserInfo() == null;
        } catch (Exception ignored) {
            return false;
        }
    }

    static String youtubeVideo(String url) {
        if (!webUrl(url)) return null;
        return youtubeVideo(uri(url));
    }

    private static String youtubeVideo(URI uri) {
        if (uri.getPort() != -1 && uri.getPort() != 443) return null;
        String host = uri.getHost().toLowerCase(Locale.ROOT), path = uri.getRawPath();
        if (host.equals("youtu.be") && path.matches("/[A-Za-z0-9_-]+")) return path.substring(1);
        if (!host.equals("youtube.com") && !host.equals("www.youtube.com") && !host.equals("m.youtube.com")) return null;
        if (path.equals("/watch") && uri.getRawQuery() != null) {
            for (String param : uri.getRawQuery().split("&"))
                if (param.matches("v=[A-Za-z0-9_-]+")) return param.substring(2);
        }
        return null;
    }

    /** The post or Article a link points to, so different links to the same one match; null for anything but a web link. */
    static String postKey(String url) {
        if (!webUrl(url)) return null;
        try {
            URI uri = uri(url);
            String path = uri.getPath();
            if (xHost(uri.getHost())) {
                Matcher status = STATUS_PATH.matcher(path);
                if (status.lookingAt()) return "status:" + status.group(1);
                Matcher article = ARTICLE_PATH.matcher(path);
                if (article.lookingAt()) return "article:" + article.group(1);
                return "x.com" + path.replaceAll("/+$", "");
            }
            String port = uri.getPort() == -1 || uri.getPort() == 443 ? "" : ":" + uri.getPort();
            String video = youtubeVideo(uri);
            if (video != null) return "youtube.com/watch?v=" + video;
            // The Reddit collector drops browser-check parameters before saving the thread.
            String host = uri.getHost().toLowerCase(Locale.ROOT);
            if (host.matches("(?:(?:www|old|m)\\.)?reddit\\.com") && path.startsWith("/r/") && path.matches("/r/[^/]+/comments/.*"))
                return host + port + uri.getRawPath().replaceAll("/+$", "");
            // A fragment is usually an anchor in the page, but #/ and #!/ name a route to another post.
            String fragment = uri.getRawFragment();
            String route = fragment != null && (fragment.startsWith("/") || fragment.startsWith("!/")) ? "#" + fragment : "";
            // Substack's app shares a post under open.substack.com, which leads to the publication's own address.
            Matcher app = SUBSTACK_APP_PATH.matcher(uri.getRawPath());
            if (host.equals("open.substack.com") && app.matches()) return app.group(1).toLowerCase(Locale.ROOT) + ".substack.com" + app.group(2);
            return host + port + uri.getRawPath().replaceAll("/+$", "") + query(uri.getRawQuery(), host, uri.getRawPath()) + route;
        } catch (Exception ignored) {
            return null;
        }
    }

    /** A query's parameters other than tracking ones, in order, since off X the query can name the post, as in /?p=123. */
    private static String query(String raw, String host, String path) {
        if (raw == null) return "";
        boolean substack = SUBSTACK_POST.matcher(path).matches()
            && (host.endsWith(".substack.com") || SUBSTACK_QUERY.matcher(raw).matches()), medium = host.equals("medium.com") || host.endsWith(".medium.com");
        List<String> kept = new ArrayList<>();
        for (String param : raw.split("&")) {
            String name = param.split("=", 2)[0];
            if (param.isEmpty() || TRACKING_PARAM.matcher(name).matches() || REFERRER.matcher(param).matches()
                || substack && SUBSTACK_PARAM.matcher(name).matches() || medium && MEDIUM_PARAM.matcher(name).matches()) continue;
            kept.add(param);
        }
        return kept.isEmpty() ? "" : "?" + String.join("&", kept);
    }

    /** The link to load: Substack shows a subscribe page in place of the post when a share link asks it to welcome you. */
    static String loadable(String url) {
        try {
            URI uri = uri(url);
            String raw = uri.getRawQuery();
            if (raw == null) return url;
            List<String> kept = new ArrayList<>();
            for (String param : raw.split("&")) if (!param.split("=", 2)[0].equals("showWelcomeOnShare")) kept.add(param);
            if (kept.size() == raw.split("&").length) return url;
            String fragment = uri.getRawFragment();
            // A path can't hold "?", so the first one starts the query.
            return url.substring(0, url.indexOf('?')) + (kept.isEmpty() ? "" : "?" + String.join("&", kept))
                + (fragment == null ? "" : "#" + fragment);
        } catch (Exception ignored) {
            return url;
        }
    }

    /** Whether the capture screen may open a link: any https page. Whether it saves is up to capture.js once it loads. */
    static boolean capturable(String url) {
        if (!webUrl(url)) return false;
        try {
            return "https".equalsIgnoreCase(uri(url).getScheme());
        } catch (Exception ignored) {
            return false;
        }
    }

    /** A page could otherwise claim another post or page, so a capture counts only from the page its source names. */
    static boolean capturedFrom(String page, String source) {
        String key = postKey(page);
        if (key == null || !key.equals(postKey(source))) return false;
        return "https".equalsIgnoreCase(uri(page).getScheme()) && "https".equalsIgnoreCase(uri(source).getScheme());
    }

    /**
     * The link to open from shared text: its first X link, else its first t.co link, else its first https link, else its
     * first web link, else null.
     * A post shared with its text can carry a t.co link of its own before the post's link.
     */
    static String sharedLink(String text) {
        if (text == null) return null;
        List<String> links = new ArrayList<>();
        Matcher match = SHARED_LINK.matcher(text);
        while (match.find()) links.add(withoutTrailingPunctuation(match.group()));
        for (String link : links) {
            if (capturable(link) && xHost(uri(link).getHost())) return link;
        }
        for (String link : links) {
            if (capturable(link) && "t.co".equalsIgnoreCase(uri(link).getHost())) return link;
        }
        for (String link : links) {
            if (capturable(link)) return link;
        }
        return links.isEmpty() ? null : links.get(0);
    }

    private static String withoutTrailingPunctuation(String link) {
        int end = link.length();
        while (end > 0 && (".,".indexOf(link.charAt(end - 1)) >= 0 || unopened(link.substring(0, end), '(', ')') || unopened(link.substring(0, end), '[', ']')
            || unopened(link.substring(0, end), '{', '}'))) end--;
        return link.substring(0, end);
    }

    private static boolean unopened(String link, char open, char close) {
        return link.charAt(link.length() - 1) == close
            && link.chars().filter(c -> c == close).count() > link.chars().filter(c -> c == open).count();
    }

    static void keepLinks(JSONObject old, JSONObject copy) throws JSONException {
        if (old.has("linkedFrom")) copy.put("linkedFrom", old.getString("linkedFrom"));
        if (old.has("fromPosts")) copy.put("fromPosts", old.optJSONArray("fromPosts"));
    }

    private static String inline(JSONObject block) {
        return inline(block, Collections.emptyList());
    }

    /** marks are ranges in the block's plainText. */
    private static String inline(JSONObject block, List<int[]> marks) {
        JSONArray runs = block.optJSONArray("runs");
        if (runs != null && runs.length() != 0) {
            StringBuilder html = new StringBuilder();
            int offset = 0;

            for(int i = 0; i < runs.length(); ++i) {
                JSONObject run = runs.optJSONObject(i);
                if (run != null) {
                    String text = marked(run.optString("text"), offset, marks);
                    offset += run.optString("text").length();
                    if (run.optBoolean("code")) {
                        text = "<code>" + text + "</code>";
                    }

                    if (run.optBoolean("italic")) {
                        text = "<em>" + text + "</em>";
                    }

                    if (run.optBoolean("bold")) {
                        text = "<strong>" + text + "</strong>";
                    }

                    if (webUrl(run.optString("url"))) {
                        text = "<a href=\"" + escape(run.optString("url")) + "\">" + text + "</a>";
                    }

                    html.append(text);
                }
            }

            return html.toString();
        } else {
            return marked(block.optString("text"), 0, marks);
        }
    }

    /** text, escaped, with what marks cover in mark tags. text starts at offset in the string the marks are ranges of. */
    private static String marked(String text, int offset, List<int[]> marks) {
        StringBuilder html = new StringBuilder();
        int at = 0;
        while (at < text.length()) {
            boolean on = covered(offset + at, marks);
            int end = at + 1;
            while (end < text.length() && covered(offset + end, marks) == on) end++;
            String part = escape(text.substring(at, end));
            html.append(on ? "<mark>" + part + "</mark>" : part);
            at = end;
        }
        return html.toString();
    }

    private static boolean covered(int at, List<int[]> marks) {
        for (int[] mark : marks) if (mark[0] <= at && at < mark[1]) return true;
        return false;
    }

    /** Site cookies go only to images on the captured page's own host, never to hosts a page names. */
    static boolean sameHost(String page, String image) {
        try {
            String host = uri(page).getHost();
            return host != null && host.equalsIgnoreCase(uri(image).getHost());
        } catch (Exception ignored) {
            return false;
        }
    }

    /**
     * Whether a stored GIF or WebP has more than one frame. Blogs save GIFs as images, unlike X's mp4 clips. It reads
     * only as far as the second frame, skipping image data, so a large GIF never sits in memory whole.
     */
    static boolean animated(InputStream stream) throws IOException {
        DataInputStream in = new DataInputStream(stream);
        byte[] head = new byte[13];
        try {
            in.readFully(head);
            if (new String(head, 0, 4, StandardCharsets.ISO_8859_1).equals("RIFF")) {
                byte[] rest = new byte[8];
                in.readFully(rest);
                return new String(head, 8, 5, StandardCharsets.ISO_8859_1).equals("WEBPV")
                    && new String(rest, 0, 3, StandardCharsets.ISO_8859_1).equals("P8X") && (rest[7] & 0x02) != 0;
            }
            if (!new String(head, 0, 3, StandardCharsets.ISO_8859_1).equals("GIF")) return false;
            skip(in, colorTable(head[10]));
            int frames = 0;
            for (int kind = in.read(); kind != -1; kind = in.read()) {
                if (kind == 0x2C) {
                    byte[] descriptor = new byte[9];
                    in.readFully(descriptor);
                    skip(in, colorTable(descriptor[8]) + 1);
                } else if (kind == 0x21) {
                    in.readUnsignedByte();
                } else {
                    return false;
                }
                // Image data and extensions both end in sub-blocks, each led by its length, until a zero length.
                for (int length = in.readUnsignedByte(); length > 0; length = in.readUnsignedByte()) skip(in, length);
                if (kind == 0x2C && ++frames > 1) return true;
            }
            return false;
        } catch (EOFException e) {
            return false;
        }
    }

    private static int colorTable(byte flags) {
        return (flags & 0x80) != 0 ? 3 << ((flags & 0x07) + 1) : 0;
    }

    private static void skip(DataInputStream in, int n) throws IOException {
        while (n > 0) {
            int skipped = in.skipBytes(n);
            if (skipped <= 0) { in.readUnsignedByte(); skipped = 1; }
            n -= skipped;
        }
    }

    static String imageExtension(String contentType) {
        String type = contentType == null ? "" : contentType.split(";")[0].trim().toLowerCase(Locale.ROOT);
        switch (type) {
            case "image/png": return "png";
            case "image/jpeg": case "image/jpg": return "jpg";
            case "image/gif": return "gif";
            case "image/webp": return "webp";
            case "image/avif": return "avif";
            // Shown only as an image, where the browser runs none of its scripts and loads nothing it links to.
            case "image/svg+xml": return "svg";
            default: return null;
        }
    }

    static String clipExtension(String contentType) {
        String type = contentType == null ? "" : contentType.split(";")[0].trim().toLowerCase(Locale.ROOT);
        return "video/mp4".equals(type) ? "mp4" : null;
    }

    static String fileType(String file) {
        String extension = file.substring(file.lastIndexOf('.') + 1);
        if ("mp4".equals(extension)) return "video/mp4";
        return "image/" + ("jpg".equals(extension) ? "jpeg" : "svg".equals(extension) ? "svg+xml" : extension);
    }

    /** Stored image names are generated by the app, so anything else in a document is ignored. */
    static boolean imageFile(String name) {
        return name != null && IMAGE_FILE.matcher(name).matches();
    }

    /** A GIF's clip is stored beside the images, named the same way. */
    static boolean clipFile(String name) {
        return name != null && CLIP_FILE.matcher(name).matches();
    }

    /** Exported HTML files show the save date and source on screen. */
    static String html(JSONObject document, Function<String, Picture> image) {
        return html(document, false, true, false, image);
    }

    /** Dark colors apply on screen only, so printing and PDF export stay black on white. Images open full size when tapped. */
    static String html(JSONObject document, boolean dark, Function<String, Picture> image) {
        return html(document, dark, false, false, image);
    }

    /** saving marks images without a file as still downloading, in the space the page measured for them. */
    static String html(JSONObject document, boolean dark, boolean saving, Function<String, Picture> image) {
        return html(document, dark, false, saving, false, image);
    }

    /**
     * marks are ranges in Passages.text(document) shown highlighted, and figures the image files shown highlighted.
     * Table cells aren't marked: a table's text in Passages repeats its cells, so a range can't name the cell it covers.
     */
    static String html(JSONObject document, boolean dark, boolean saving, Function<String, Picture> image, List<int[]> marks, Set<String> figures) {
        return html(document, dark, false, saving, false, image, marks, figures);
    }

    private static String html(JSONObject document, boolean dark, boolean export, boolean saving, Function<String, Picture> image) {
        return html(document, dark, export, saving, false, image);
    }

    /** An EPUB chapter: the exported page as XHTML, which e-readers parse as XML. GIF clips stay out, as their first frames. */
    static String xhtml(JSONObject document, Function<String, Picture> image) {
        return html(document, false, true, false, true, image);
    }

    private static String html(JSONObject document, boolean dark, boolean export, boolean saving, boolean xml, Function<String, Picture> image) {
        return html(document, dark, export, saving, xml, image, Collections.emptyList(), Collections.emptySet());
    }

    private static String html(JSONObject document, boolean dark, boolean export, boolean saving, boolean xml, Function<String, Picture> image,
            List<int[]> marks, Set<String> figures) {
        Map<JSONObject, List<int[]>> blockMarks = blockMarks(document, marks);
        String title = document.optString("title");
        Matcher thread = THREAD_TITLE.matcher(title);
        boolean isThread = thread.matches();
        StringBuilder html = new StringBuilder(xml ? "<?xml version='1.0' encoding='utf-8'?><!DOCTYPE html><html xmlns='http://www.w3.org/1999/xhtml'><head><meta charset='utf-8'/><title>"
            + escape(title) + "</title><style>" + STYLE + "</style></head><body>" : "<!doctype html><html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'><meta http-equiv='Content-Security-Policy' content=\"default-src 'none'; img-src data: 'self'; media-src data: 'self'; style-src 'unsafe-inline'\"><title>" + escape(title) + "</title><style>" + STYLE + (export ? "" : ".print-info{display:none}@media print{.print-info{display:block}}" + MARKS) + (dark ? "@media screen{body{color:#eee;background:#000}a{color:#eee}hr{border-top-color:#eee}img[src$='.svg']{background:#fff}}" : "") + "</style></head><body>");
        String source = document.optString("source");
        String open = webUrl(source) ? "<a href=\"" + escape(source) + "\">Open original</a>" : "";
        String byline;
        if (isThread) {
            html.append("<h1>@").append(thread.group(1)).append("</h1>");
            byline = thread.group(2).equals("1") ? "Post" : thread.group(2) + " posts";
            if (!open.isEmpty()) byline += " · " + open;
        } else {
            html.append("<h1>").append(escape(title)).append("</h1>");
            String author = author(source);
            byline = author.isEmpty() ? open : author + (open.isEmpty() ? "" : " · " + open);
        }
        if (!byline.isEmpty()) html.append("<p class='byline'>").append(byline).append("</p>");

        JSONArray blocks = document.optJSONArray("blocks");
        if (blocks != null && isThread) {
            List<List<JSONObject>> posts = new ArrayList<>();
            posts.add(new ArrayList<>());
            for (int i = 0; i < blocks.length(); ++i) {
                JSONObject block = blocks.optJSONObject(i);
                if (block == null) continue;
                if ("divider".equals(block.optString("kind"))) posts.add(new ArrayList<>());
                else posts.get(posts.size() - 1).add(block);
            }
            for (int i = 0; i < posts.size(); ++i) {
                if (i > 0) html.append(xml ? "<hr/>" : "<hr>");
                JSONObject link = null;
                for (JSONObject block : posts.get(i)) {
                    if ("link".equals(block.optString("kind")) && webUrl(block.optString("url"))) link = block;
                }
                if (link != null) {
                    html.append("<p class='post-meta'><a href=\"").append(escape(link.optString("url"))).append("\"><span>").append(i + 1).append(" / ").append(posts.size())
                        .append("</span><span>").append(escape(postDate(link.optString("text")))).append("</span></a></p>");
                }
                List<JSONObject> body = new ArrayList<>(posts.get(i));
                body.remove(link);
                renderBlocks(html, document, body, image, !export, saving, xml, blockMarks, figures);
            }
        } else if (blocks != null) {
            List<JSONObject> all = new ArrayList<>();
            for (int i = 0; i < blocks.length(); ++i) {
                JSONObject block = blocks.optJSONObject(i);
                if (block != null) all.add(block);
            }
            renderBlocks(html, document, all, image, !export, saving, xml, blockMarks, figures);
        }

        String savedAt = document.optString("savedAt");
        if (!savedAt.isEmpty()) {
            html.append("<div class='print-info'>Saved ").append(escape(savedAt)).append(xml ? "<br/>" : "<br>").append(escape(source)).append("</div>");
        }
        html.append("</body></html>");
        return xml ? xmlText(html.toString()) : html.toString();
    }

    /** text without the control characters XML can't hold, which a page's text can carry. */
    static String xmlText(String text) {
        return text.replaceAll("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F\\uFFFE\\uFFFF]", "");
    }

    /**
     * marks, ranges in Passages.text(document), as ranges in the string each block shows: its plainText, or its quotation.
     * Passages trims a block's plainText, so a range there starts past the whitespace the trim removed.
     */
    private static Map<JSONObject, List<int[]>> blockMarks(JSONObject document, List<int[]> marks) {
        Map<JSONObject, List<int[]>> shown = new IdentityHashMap<>();
        JSONArray blocks = document.optJSONArray("blocks");
        if (marks.isEmpty() || blocks == null) return shown;
        int[] starts = Passages.starts(document);
        for (int i = 0; i < starts.length; i++) {
            JSONObject block = blocks.optJSONObject(i);
            if (starts[i] < 0 || "table".equals(block.optString("kind")) || "image".equals(block.optString("kind"))) continue;
            String quote = quotation(document, block), text = quote.isEmpty() ? plainText(block) : quote;
            int lead = 0, length = quote.isEmpty() ? text.trim().length() : text.length();
            while (quote.isEmpty() && lead < text.length() && text.charAt(lead) <= ' ') lead++;
            List<int[]> ranges = new ArrayList<>();
            for (int[] mark : marks) {
                int from = Math.max(mark[0], starts[i]), to = Math.min(mark[1], starts[i] + length);
                if (from < to) ranges.add(new int[] {from - starts[i] + lead, to - starts[i] + lead});
            }
            if (!ranges.isEmpty()) shown.put(block, ranges);
        }
        return shown;
    }

    static String quotation(JSONObject document, JSONObject block) {
        JSONArray quotes = document.optJSONArray("quotes");
        JSONObject quote = quotes == null ? null : quotes.optJSONObject(block.optInt("quote", -1));
        if (quote == null) return "";
        String author = quote.optString("author"), text = quote.optString("text");
        // A quote of only a picture still says whose it is.
        if (text.isEmpty()) return author.isEmpty() ? "" : "@" + author;
        return (author.isEmpty() ? "Quoted post" : "@" + author) + "\n" + text;
    }

    /** Consecutive list items share open lists, so screen readers announce them as lists; other blocks close every open list. */
    private static void renderBlocks(StringBuilder html, JSONObject document, List<JSONObject> blocks, Function<String, Picture> image, boolean zoom, boolean saving, boolean xml,
            Map<JSONObject, List<int[]>> blockMarks, Set<String> figures) {
        List<String> open = new ArrayList<>();
        for (JSONObject block : blocks) {
            List<int[]> marks = blockMarks.containsKey(block) ? blockMarks.get(block) : Collections.emptyList();
            if (!"listItem".equals(block.optString("kind"))) {
                closeLists(html, open, 0);
                String quote = quotation(document, block);
                if (!quote.isEmpty()) {
                    html.append("<blockquote>").append(marked(quote, 0, marks));
                    String link = block.optString("url");
                    if (webUrl(link)) html.append("\n<a href=\"").append(escape(link)).append("\">Quoted post</a>");
                    html.append("</blockquote>");
                } else if (block.optBoolean("ofQuote")) {
                    // A quoted post's picture goes in the box its words are in.
                    if (html.lastIndexOf("</blockquote>") == html.length() - "</blockquote>".length()) html.setLength(html.length() - "</blockquote>".length());
                    else html.append("<blockquote>");
                    block(html, block, image, zoom, saving, xml, marks, figures.contains(block.optString("file")));
                    html.append("</blockquote>");
                } else block(html, block, image, zoom, saving, xml, marks, figures.contains(block.optString("file")));
                continue;
            }
            int depth = Math.max(1, Math.min(8, block.optInt("depth", 1)));
            String marker = block.optString("marker", "•");
            boolean ordered = marker.matches("-?\\d+\\.");
            String tag = ordered ? "ol" : "ul";
            closeLists(html, open, depth);
            if (open.size() == depth && open.get(depth - 1).equals(tag)) {
                html.append("</li>");
            } else {
                closeLists(html, open, depth - 1);
            }
            // A list that starts deeper than the one around it still needs a list item to sit in.
            while (open.size() < depth) {
                html.append('<').append(tag).append('>');
                open.add(tag);
                if (open.size() < depth) html.append("<li>");
            }
            html.append(ordered ? "<li value=\"" + marker.substring(0, marker.length() - 1) + "\">" : "<li>").append(inline(block, marks));
        }
        closeLists(html, open, 0);
    }

    private static void closeLists(StringBuilder html, List<String> open, int level) {
        while (open.size() > level) html.append("</li></").append(open.remove(open.size() - 1)).append('>');
    }

    private static void block(StringBuilder html, JSONObject block, Function<String, Picture> image, boolean zoom, boolean saving, boolean xml,
            List<int[]> marks, boolean markedFigure) {
        String text = inline(block, marks);
        switch (block.optString("kind")) {
            case "divider":
                html.append(xml ? "<hr/>" : "<hr>");
                break;
            case "table": {
                html.append("<div class='table'><table>");
                String caption = block.optString("caption");
                if (!caption.isEmpty()) {
                    Map<String, Object> shown = new LinkedHashMap<>();
                    shown.put("text", caption);
                    shown.put("runs", block.optJSONArray("captionRuns"));
                    html.append("<caption>").append(inline(new JSONObject(shown))).append("</caption>");
                }
                JSONArray rows = block.optJSONArray("rows");
                for (int r = 0; rows != null && r < rows.length(); r++) {
                    JSONArray cells = rows.optJSONArray(r);
                    if (cells == null) continue;
                    html.append("<tr>");
                    for (int c = 0; c < cells.length(); c++) {
                        JSONObject cell = cells.optJSONObject(c);
                        if (cell == null) continue;
                        String tag = cell.optBoolean("header") ? "th" : "td";
                        // HTML's own span limits, so a long span keeps every row under it.
                        int across = Math.max(1, Math.min(1000, cell.optInt("colspan", 1))), down = Math.max(1, Math.min(65534, cell.optInt("rowspan", 1)));
                        html.append('<').append(tag).append(across > 1 ? " colspan=\"" + across + "\"" : "").append(down > 1 ? " rowspan=\"" + down + "\"" : "").append('>')
                            .append(inline(cell)).append("</").append(tag).append('>');
                    }
                    html.append("</tr>");
                }
                html.append("</table></div>");
                break;
            }
            case "heading":
                int level = Math.max(2, Math.min(6, block.optInt("level", 2)));
                html.append("<h").append(level).append(">").append(text).append("</h").append(level).append(">");
                break;
            case "code":
                html.append("<pre>").append(marked(block.optString("text"), 0, marks)).append("</pre>");
                break;
            case "quote":
                html.append("<blockquote>").append(text).append("</blockquote>");
                break;
            case "link":
                if (webUrl(block.optString("url"))) {
                    html.append("<p><a href=\"").append(escape(block.optString("url"))).append("\">").append(text).append("</a></p>");
                }
                break;
            case "image":
                text = escape(block.optString("text"));
                Picture picture = imageFile(block.optString("file")) ? image.apply(block.optString("file")) : null;
                Picture clip = !xml && clipFile(block.optString("clip")) ? image.apply(block.optString("clip")) : null;
                // The original's link, kept for videos, whose poster frame alone is saved.
                String original = webUrl(block.optString("link")) ? escape(block.optString("link")) : null;
                String caption = original == null ? text : "<a href=\"" + original + "\">" + text + "</a>";
                String figure = markedFigure ? "<figure class='marked'>" : "<figure>";
                if (clip != null) {
                    // Controls instead of autoplay, so an e-ink screen stays still until the reader taps play.
                    html.append(figure).append("<video src=\"").append(clip.src).append('"');
                    if (picture != null) html.append(" poster=\"").append(picture.src).append('"');
                    html.append(" controls loop muted playsinline preload=\"metadata\" aria-label=\"").append(text).append("\"></video></figure>");
                } else if (picture != null) {
                    // Width and height reserve the image's space before it loads, so the page doesn't shift under the reader.
                    String img = "<img src=\"" + (picture.still != null ? picture.still : picture.src) + "\" alt=\"" + text + "\""
                        + (picture.width > 0 && picture.height > 0 ? " width=\"" + picture.width + "\" height=\"" + picture.height + "\"" : "")
                        + (picture.lift > 1 ? " style=\"--lift:" + String.format(Locale.ROOT, "%.3f", picture.lift) + "\"" : "") + (xml ? "/>" : ">");
                    html.append(figure).append(zoom ? "<a href=\"" + picture.src + "\">" + img + "</a>" : img);
                    String label = !text.isEmpty() && !"Image".equals(text) ? caption : "";
                    // Tapping opens the image full size, which plays an animated one.
                    if (picture.still != null && zoom) label += (label.isEmpty() ? "" : " · ") + "GIF, tap to play";
                    if (!label.isEmpty()) html.append("<figcaption>").append(label).append("</figcaption>");

                    html.append("</figure>");
                } else if (saving && block.optInt("width") > 0 && block.optInt("height") > 0) {
                    // The page's size for the image, so the article doesn't shift when the downloaded image replaces this.
                    int width = block.optInt("width"), height = block.optInt("height");
                    html.append(figure).append("<div class='pending' style='width:").append(width).append("px;aspect-ratio:").append(width).append('/').append(height)
                        .append("'>Saving image…</div>");
                    // The caption the downloaded image gets, so it takes the same lines now.
                    if (!text.isEmpty() && !"Image".equals(text)) html.append("<figcaption>").append(caption).append("</figcaption>");
                    html.append("</figure>");
                } else if (saving) {
                    html.append("<p class='note'>Saving image…</p>");
                } else {
                    html.append("<p class='note'>Image unavailable offline: ").append(caption).append("</p>");
                }
                break;
            default:
                Matcher placeholder = PLACEHOLDER.matcher(block.optString("text").trim());
                if (block.optJSONArray("runs") == null && placeholder.matches()) {
                    String note = escape(placeholder.group(1));
                    String url = block.optString("url");
                    html.append("<p class='note'>").append(webUrl(url) ? "<a href=\"" + escape(url) + "\">" + note + "</a>" : note).append("</p>");
                } else {
                    html.append("<p>").append(text).append("</p>");
                }
        }
    }
}
