package dev.xave.reader;

import java.util.Arrays;
import org.json.JSONArray;
import org.json.JSONObject;

final class Passages {
    static String text(JSONObject doc) {
        return walk(doc, null);
    }

    /** Where each of doc's blocks, by index, starts in text(doc), or -1 for one that adds no text. */
    static int[] starts(JSONObject doc) {
        JSONArray blocks = doc.optJSONArray("blocks");
        int[] starts = new int[blocks == null ? 0 : blocks.length()];
        Arrays.fill(starts, -1);
        walk(doc, starts);
        return starts;
    }

    private static String walk(JSONObject doc, int[] starts) {
        StringBuilder out = new StringBuilder();
        JSONArray blocks = doc.optJSONArray("blocks");
        for (int i = 0; blocks != null && i < blocks.length(); i++) {
            JSONObject block = blocks.optJSONObject(i);
            if (block == null || "link".equals(block.optString("kind"))) continue;
            String quote = ReaderDocument.quotation(doc, block);
            StringBuilder part = new StringBuilder(!quote.isEmpty() ? quote
                : "image".equals(block.optString("kind")) ? block.optString("pageText") : ReaderDocument.plainText(block).trim());
            JSONArray rows = block.optJSONArray("rows");
            for (int r = 0; rows != null && r < rows.length(); r++) {
                JSONArray row = rows.optJSONArray(r);
                if (part.length() > 0) part.append('\n');
                for (int c = 0; row != null && c < row.length(); c++) {
                    JSONObject cell = row.optJSONObject(c);
                    if (cell == null) continue;
                    if (c > 0) part.append(" · ");
                    part.append(ReaderDocument.plainText(cell));
                }
            }
            if (part.length() == 0) continue;
            if (out.length() > 0) out.append("\n\n");
            if (starts != null) starts[i] = out.length();
            out.append(part);
        }
        return out.toString();
    }

    static int skipSpace(String text, int offset) {
        while (offset < text.length() && Character.isWhitespace(text.charAt(offset))) offset++;
        return offset;
    }
}
