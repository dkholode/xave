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
        if (file(article).exists()) add(notes, Files.readAllBytes(file(article).toPath()));
        return notes;
    }

    static List<JSONObject> read(File article) throws Exception {
        List<JSONObject> marks = new ArrayList<>(records(article).values());
        marks.sort(java.util.Comparator.comparingInt(mark -> mark.optInt("at")));
        return marks;
    }

    static void change(File article, JSONObject mark, boolean remove) throws Exception {
        synchronized (DocumentFiles.changing) {
            if (!article.isFile()) throw new java.io.FileNotFoundException();
            Map<String, JSONObject> notes = records(article);
            String id = mark.has("id") ? mark.getString("id") : UUID.randomUUID().toString();
            if (remove) notes.remove(id);
            else notes.put(id, mark.put("id", id));
            DocumentFiles.writeAtomic(file(article), encode(notes));
        }
    }

    /** Adds the highlights in incoming that article lacks, keeping its own where both have one. Null when none are new. */
    static String combined(File article, byte[] incoming) throws Exception {
        Map<String, JSONObject> notes = records(article);
        return add(notes, incoming) ? encode(notes) : null;
    }

    private static String encode(Map<String, JSONObject> notes) throws Exception {
        String json = new JSONArray(notes.values()).toString();
        if (json.getBytes(StandardCharsets.UTF_8).length > LIMIT) throw new java.io.IOException("Too many highlights");
        return json;
    }

    private static boolean add(Map<String, JSONObject> notes, byte[] bytes) throws Exception {
        JSONArray items = new JSONArray(new String(bytes, StandardCharsets.UTF_8));
        boolean added = false;
        for (int i = 0; i < items.length(); i++) {
            JSONObject mark = items.getJSONObject(i);
            String id = UUID.fromString(mark.getString("id")).toString();
            if (mark.getInt("at") < 0 || mark.getString("quote").isEmpty()) throw new java.io.IOException("Invalid highlight");
            if (notes.putIfAbsent(id, mark) == null) added = true;
        }
        return added;
    }
}
