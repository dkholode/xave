package dev.xave.reader;

import static org.junit.Assert.assertEquals;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

public final class PassagesTest {
    @Test public void proseAndTableCellsReadInOrderWithoutOriginalLinks() throws Exception {
        JSONObject doc = new JSONObject().put("blocks", new JSONArray()
            .put(new JSONObject("{kind:'text',runs:[{text:'Start '},{text:'here.'}]}"))
            .put(new JSONObject("{kind:'link',text:'Original post'}"))
            .put(new JSONObject("{kind:'table',rows:[[{text:'One'},{text:'Two'}],[{text:'Three'},{text:'Four'}]]}")));
        assertEquals("Start here.\n\nOne · Two\nThree · Four", Passages.text(doc));
    }
}
