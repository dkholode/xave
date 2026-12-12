package dev.xave.reader;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONObject;

final class ReadingNotes {
    static File file(File article) { return new File(article + ".notes"); }

    static final int LIMIT = 512 * 1024;

    private static Map<String, JSONObject> records(File article) throws Exception {
        Map<String, JSONObject> notes = new TreeMap<>();
        if (file(article).exists()) merge(notes, Files.readAllBytes(file(article).toPath()));
        return notes;
    }

    static List<JSONObject> read(File article) throws Exception {
        List<JSONObject> visible = new ArrayList<>();
        for (JSONObject mark : records(article).values()) if (!mark.optBoolean("removed")) visible.add(mark);
        visible.sort(java.util.Comparator.comparingInt(mark -> mark.optInt("at")));
        return visible;
    }

    static void change(File article, JSONObject mark, boolean remove) throws Exception {
        synchronized (DocumentFiles.changing) {
            if (!article.isFile()) throw new java.io.FileNotFoundException();
            Map<String, JSONObject> notes = records(article);
            String id = mark.has("id") ? mark.getString("id") : UUID.randomUUID().toString();
            JSONObject prior = notes.get(id);
            long time = Math.max(System.currentTimeMillis(), prior == null ? 0 : prior.getLong("time") + 1);
            // Keep only the ID and revision of a removal so another device cannot restore the old text.
            JSONObject next = remove ? new JSONObject().put("removed", true) : mark;
            notes.put(id, next.put("id", id).put("time", time));
            DocumentFiles.writeAtomic(file(article), encode(notes));
        }
    }

    static String combined(File article, byte[] incoming) throws Exception {
        Map<String, JSONObject> notes = records(article);
        return merge(notes, incoming) ? encode(notes) : null;
    }

    private static String encode(Map<String, JSONObject> notes) throws Exception {
        String json = new JSONArray(notes.values()).toString();
        if (json.getBytes(StandardCharsets.UTF_8).length > LIMIT) throw new java.io.IOException("Too many highlights");
        return json;
    }

    private static boolean merge(Map<String, JSONObject> notes, byte[] bytes) throws Exception {
        JSONArray items = new JSONArray(new String(bytes, StandardCharsets.UTF_8));
        boolean changed = false;
        for (int i = 0; i < items.length(); i++) {
            JSONObject mark = items.getJSONObject(i);
            String id = UUID.fromString(mark.getString("id")).toString();
            long time = mark.getLong("time");
            if (time < 0 || time == Long.MAX_VALUE || !mark.optBoolean("removed")
                    && (mark.getInt("at") < 0 || mark.getString("quote").isEmpty())) throw new java.io.IOException("Invalid highlight");
            JSONObject previous = notes.get(id);
            if (previous == null || time > previous.getLong("time") || time == previous.getLong("time")
                    && mark.toString().compareTo(previous.toString()) > 0) {
                notes.put(id, mark);
                changed = true;
            }
        }
        return changed;
    }
}
