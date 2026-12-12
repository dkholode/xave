package dev.xave.reader;

import org.json.JSONArray;
import org.json.JSONObject;

final class Passages {
    static String text(JSONObject doc) {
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
            out.append(part);
        }
        return out.toString();
    }

    static int end(String text, int start) {
        int space = start;
        for (int i = start; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isWhitespace(c)) space = i;
            if (c == '\n' || ".!?。！？".indexOf(c) >= 0
                    && (i + 1 == text.length() || Character.isWhitespace(text.charAt(i + 1)))) return i + 1;
            // Speech engines limit utterance length, even for one unbroken code block.
            if (i - start >= 1800) return space > start ? space : Character.isLowSurrogate(c) ? i - 1 : i;
        }
        return text.length();
    }

    static int locate(String text, String quote, int original) {
        if (quote.isEmpty()) return -1;
        int left = text.lastIndexOf(quote, original);
        int right = text.indexOf(quote, original);
        if (left < 0) return right;
        return right < 0 || original - left <= right - original ? left : right;
    }

    static int skipSpace(String text, int offset) {
        while (offset < text.length() && Character.isWhitespace(text.charAt(offset))) offset++;
        return offset;
    }

    static int speechStart(String text, int offset, int pageStart) {
        if (offset >= text.length() - 1) return skipSpace(text, pageStart);
        return skipSpace(text, Math.max(pageStart, sentence(text, offset)));
    }

    static int sentence(String text, int offset) {
        int start = text.lastIndexOf('\n', Math.max(0, offset - 1)) + 1;
        for (int i = skipSpace(text, start); i < text.length();) {
            int end = end(text, i);
            if (end > offset) return i;
            i = skipSpace(text, end);
        }
        return text.length();
    }
}
