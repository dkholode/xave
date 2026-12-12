package dev.xave.reader;

import static org.junit.Assert.assertEquals;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

public final class PassagesTest {
    @Test public void listeningResumesAtTheSentenceWithoutLeavingThePage() {
        String text = "The first line crosses the page. Next sentence.";
        assertEquals(15, Passages.speechStart(text, 15, 15));
        assertEquals(15, Passages.speechStart(text, 26, 15));
        assertEquals(33, Passages.speechStart(text, 39, 15));
        assertEquals(15, Passages.speechStart(text, text.length() - 1, 15));
    }

    @Test public void resumeAtTheSameSentenceAfterAnIntroductionIsAdded() {
        String before = "Old. Read 3.14 carefully. Then stop.";
        assertEquals("Read 3.14 carefully.", before.substring(5, Passages.end(before, 5)));
        assertEquals(11, Passages.locate("Intro " + before, "Read 3.14 carefully.", 5));
        assertEquals(-1, Passages.locate("Unrelated body.", "Deleted.", 10));
    }

    @Test public void proseAndTableCellsReadInOrderWithoutOriginalLinks() throws Exception {
        JSONObject doc = new JSONObject().put("blocks", new JSONArray()
            .put(new JSONObject("{kind:'text',runs:[{text:'Start '},{text:'here.'}]}"))
            .put(new JSONObject("{kind:'link',text:'Original post'}"))
            .put(new JSONObject("{kind:'table',rows:[[{text:'One'},{text:'Two'}],[{text:'Three'},{text:'Four'}]]}")));
        assertEquals("Start here.\n\nOne · Two\nThree · Four", Passages.text(doc));
    }
}
