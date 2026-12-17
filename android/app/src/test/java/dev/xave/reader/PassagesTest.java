package dev.xave.reader;

import static org.junit.Assert.assertArrayEquals;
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

    @Test public void blocksStartWhereTheirTextBeginsAndBlocksWithoutTextHaveNoStart() throws Exception {
        JSONObject doc = new JSONObject().put("blocks", new JSONArray()
            .put(new JSONObject("{kind:'text',text:'Start here.'}"))
            .put(new JSONObject("{kind:'link',text:'Original post'}"))
            .put(new JSONObject("{kind:'table',rows:[[{text:'One'},{text:'Two'}]]}"))
            .put(new JSONObject("{kind:'text',text:'  '}"))
            .put(new JSONObject("{kind:'text',text:'  Last'}")));
        assertEquals("Start here.\n\nOne · Two\n\nLast", Passages.text(doc));
        assertArrayEquals(new int[] {0, -1, 13, -1, 24}, Passages.starts(doc));
    }
}
