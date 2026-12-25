package dev.xave.reader;

import java.io.ByteArrayInputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.xml.parsers.SAXParserFactory;
import org.json.JSONArray;
import org.json.JSONObject;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

final class Subscriptions {
    /** Posts a feed remembers beyond those it lists, so one it drops for a while isn't queued again when it returns. */
    static final int SEEN_LIMIT = 200;

    /**
     * The posts of a feed, listed newest first, to queue, oldest first: each one not seen, matched by post so changed
     * tracking parameters don't count as new. With none seen, the first check, only the newest.
     */
    static List<String> fresh(List<String> seen, List<String> posts) {
        Set<String> known = new HashSet<>();
        for (String key : seen) known.add(current(key));
        List<String> queue = new ArrayList<>();
        for (String post : posts) {
            if (known.add(ReaderDocument.postKey(post))) queue.add(0, post);
            if (seen.isEmpty()) break;
        }
        return queue;
    }

    /**
     * The posts to remember as seen, most recently listed first: the feed's posts other than those that failed to queue,
     * so the next check tries them again, then earlier ones up to SEEN_LIMIT.
     */
    static List<String> remember(List<String> seen, List<String> posts, Collection<String> unqueued) {
        Set<String> failed = new HashSet<>();
        for (String post : unqueued) failed.add(ReaderDocument.postKey(post));
        Set<String> kept = new LinkedHashSet<>();
        for (String post : posts) {
            String key = ReaderDocument.postKey(post);
            if (!failed.contains(key)) kept.add(key);
        }
        int limit = Math.max(SEEN_LIMIT, kept.size());
        for (int i = 0; i < seen.size() && kept.size() < limit; i++) kept.add(current(seen.get(i)));
        return new ArrayList<>(kept);
    }

    /** The validator to store: none when a post failed to queue, so the next check reads the feed and tries it again. */
    static String validator(String validator, Collection<String> unqueued) {
        return unqueued.isEmpty() ? validator : null;
    }

    /** A remembered post key as postKey() makes it now, since an older version kept parameters this one drops. */
    private static String current(String key) {
        String now = key.matches("(status|article):.*") ? null : ReaderDocument.postKey("https://" + key);
        return now == null ? key : now;
    }

    /** Where the ASCII text next starts in the bytes, or -1. */
    private static int find(byte[] bytes, String text, int from) {
        for (int i = from; i <= bytes.length - text.length(); i++) {
            int n = 0;
            while (n < text.length() && bytes[i + n] == text.charAt(n)) n++;
            if (n == text.length()) return i;
        }
        return -1;
    }

    static List<String> entries(byte[] bytes, String url) throws Exception {
        // A document type that only names one, as older RSS has, goes unread. One with declarations of its own is refused.
        // Moving what comes before it up to what follows, in the array given, spares a large feed copies of its whole text.
        int from = 0, start = find(bytes, "<!DOCTYPE", 0);
        if (start >= 0) {
            int end = find(bytes, ">", start) + 1;
            if (end == 0 || !new String(bytes, start, end - start, StandardCharsets.UTF_8).matches("<!DOCTYPE[^<>\\[\\]]*>"))
                throw new SAXException("No DTDs in feeds");
            from = end - start;
            System.arraycopy(bytes, 0, bytes, from, start);
            if (find(bytes, "<!DOCTYPE", from) >= 0) throw new SAXException("No DTDs in feeds");
        }
        Reader xml = new InputStreamReader(new ByteArrayInputStream(bytes, from, bytes.length - from), StandardCharsets.UTF_8);
        URI base = URI.create(url);
        Set<String> stories = new LinkedHashSet<>();
        SAXParserFactory factory = SAXParserFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.newSAXParser().parse(new InputSource(xml), new DefaultHandler() {
            int depth, entry;
            StringBuilder link;
            boolean found;

            @Override public InputSource resolveEntity(String publicId, String systemId) throws SAXException {
                throw new SAXException("No external entities");
            }

            @Override public void startElement(String ns, String tag, String name, Attributes attrs) {
                depth++;
                if (entry == 0 && ("item".equals(tag) || "entry".equals(tag))) {
                    entry = depth;
                    found = false;
                } else if (entry > 0 && depth == entry + 1 && "link".equals(tag) && !found) {
                    String rel = attrs.getValue("rel");
                    if (rel != null && !"alternate".equals(rel)) return;
                    String href = attrs.getValue("href");
                    if (href != null) add(href); else link = new StringBuilder();
                }
            }

            @Override public void characters(char[] data, int start, int length) {
                if (link != null) link.append(data, start, length);
            }

            @Override public void endElement(String ns, String tag, String name) {
                if (depth == entry + 1 && link != null) { add(link.toString()); link = null; }
                if (depth == entry) entry = 0;
                depth--;
            }

            private void add(String value) {
                if (value.trim().isEmpty()) return;
                try {
                    String resolved = base.resolve(value.trim()).toString();
                    if (ReaderDocument.capturable(resolved)) { stories.add(resolved); found = true; }
                } catch (IllegalArgumentException invalid) { }
            }
        });
        return new ArrayList<>(stories);
    }

    /** The text without the subtitle and asides, which captures by older versions of Xave left out. */
    private static String body(JSONObject doc) {
        JSONArray blocks = doc.optJSONArray("blocks"), kept = new JSONArray();
        for (int i = 0; blocks != null && i < blocks.length(); i++) {
            JSONObject block = blocks.optJSONObject(i);
            if (block != null && !block.optBoolean("aside")) kept.put(block);
        }
        Map<String, Object> body = new HashMap<>();
        body.put("blocks", kept);
        body.put("quotes", doc.optJSONArray("quotes"));
        return Passages.text(new JSONObject(body));
    }

    private static final String CUT = "[Post cut off — see original]";

    /** Whether after has a cut off post that before may hold more of: any but one before holds as the same words. */
    private static boolean cutsShort(JSONObject before, JSONObject after) {
        if (!after.optBoolean("cut")) return false;
        Set<String> had = new HashSet<>();
        JSONArray saved = before.optJSONArray("blocks"), blocks = after.optJSONArray("blocks");
        // Each post ends with its link, which tells it from another that starts with the same words.
        String post = "";
        for (int i = saved == null ? -1 : saved.length() - 1; i >= 0; i--) {
            JSONObject block = saved.optJSONObject(i);
            if (block == null) continue;
            if ("link".equals(block.optString("kind"))) post = block.optString("url");
            // Only a post saved without any words has nothing more to lose than this line.
            JSONObject above = i == 0 ? null : saved.optJSONObject(i - 1);
            if (CUT.equals(block.optString("text")) && above != null && "text".equals(above.optString("kind"))) continue;
            had.add(post + "\n" + block.optString("text"));
        }
        for (int i = 0; blocks != null && i < blocks.length(); i++) {
            JSONObject block = blocks.optJSONObject(i), words = i == 0 ? null : blocks.optJSONObject(i - 1);
            if (block == null || !CUT.equals(block.optString("text"))) continue;
            // A post none of whose words came has only this line.
            if (words == null || !"text".equals(words.optString("kind"))) words = block;
            if (!had.contains(block.optString("url") + "\n" + words.optString("text"))) return true;
        }
        return false;
    }

    static int firstChange(JSONObject before, JSONObject after) {
        String old = Passages.text(before), fresh = Passages.text(after);
        if (fresh.isEmpty() || cutsShort(before, after) || old.equals(fresh) || old.startsWith(fresh)
                || ReaderDocument.postCount(after) < ReaderDocument.postCount(before)
                || ReaderDocument.imageCount(after, before) < ReaderDocument.imageCount(before)
                || fresh.length() < old.length() * 0.8) return -1;
        // A new subtitle or aside can't make up for the end of an article that didn't load.
        String oldBody = body(before), freshBody = body(after);
        if (!oldBody.equals(freshBody) && oldBody.startsWith(freshBody) || freshBody.length() < oldBody.length() * 0.8) return -1;
        int at = 0;
        while (at < old.length() && at < fresh.length() && old.charAt(at) == fresh.charAt(at)) at++;
        if (at == old.length()) return Passages.skipSpace(fresh, at);
        return fresh.lastIndexOf('\n', at) + 1;
    }
}
