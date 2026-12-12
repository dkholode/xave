package dev.xave.reader;

import static org.junit.Assert.assertEquals;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class ReadingSessionTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    @Test public void pageTurnsAdjustTheBudgetWithoutCountingSkipsOrLongBreaks() throws Exception {
        int pace = ReadingSession.pace(220, 100, 30000);
        assertEquals(215, pace);
        assertEquals(215, ReadingSession.pace(pace, 100, 1000));
        assertEquals(215, ReadingSession.pace(pace, 100, 600000));
        File story = article("story.json", 430);
        List<File> files = Collections.singletonList(story);
        assertEquals(files, ReadingSession.plan(files, Collections.emptyMap(), 2, pace, false).items);
        assertEquals(0, ReadingSession.plan(files, Collections.emptyMap(), 2, 200, false).items.size());
        assertEquals(0, ReadingSession.plan(files, Collections.emptyMap(), 2, pace, true).items.size());
    }

    @Test public void startedArticlesComeFirstFinishedOnesAreLeftOutAndOnlyTheUnreadPartCounts() throws Exception {
        File fresh = article("fresh.json", 440);
        File half = article("half.json", 880);
        File done = article("done.json", 220);
        File quarter = article("quarter.json", 220);
        Map<String, Float> positions = new HashMap<>();
        positions.put("half.json", 0.5f);
        positions.put("done.json", 0.99f);
        positions.put("quarter.json", 0.25f);

        ReadingSession session = ReadingSession.plan(Arrays.asList(fresh, half, done, quarter), positions, 30);

        // half: 440 words left is 2 minutes. quarter: 165 words left rounds up to 1. fresh: 440 words is 2.
        assertEquals(Arrays.asList(half, quarter, fresh), session.items);
        assertEquals(5, session.minutes);
    }

    @Test public void anArticleTooLongForTheTimeLeftIsSkippedForShorterOnesAfterIt() throws Exception {
        File five = article("five.json", 1100);
        File ten = article("ten.json", 2200);
        File one = article("one.json", 220);
        Map<String, Float> positions = Collections.emptyMap();

        ReadingSession session = ReadingSession.plan(Arrays.asList(five, ten, one), positions, 7);
        assertEquals(Arrays.asList(five, one), session.items);
        assertEquals(6, session.minutes);

        ReadingSession none = ReadingSession.plan(Arrays.asList(five, ten), positions, 4);
        assertEquals(Collections.emptyList(), none.items);
        assertEquals(0, none.minutes);
    }

    @Test public void aCorruptOrMissingFileIsLeftOut() throws Exception {
        File corrupt = folder.newFile("corrupt.json");
        Files.write(corrupt.toPath(), "{\"blocks\": [".getBytes(StandardCharsets.UTF_8));
        File missing = new File(folder.getRoot(), "missing.json");
        File noBody = folder.newFile("empty.json");
        Files.write(noBody.toPath(), "{}".getBytes(StandardCharsets.UTF_8));
        File good = article("good.json", 220);

        ReadingSession session = ReadingSession.plan(Arrays.asList(corrupt, missing, noBody, good), Collections.emptyMap(), 10);

        assertEquals(Collections.singletonList(good), session.items);
        assertEquals(1, session.minutes);
    }

    private File article(String name, int words) throws Exception {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < words; i++) text.append(i == 0 ? "" : " ").append("word");
        JSONObject document = new JSONObject()
            .put("title", name)
            .put("source", "https://example.substack.com/p/" + name)
            .put("blocks", new JSONArray()
                .put(new JSONObject().put("kind", "text").put("text", text.toString()))
                .put(new JSONObject().put("kind", "image").put("text", "a long description of the picture that nobody reads as article text")));
        File file = folder.newFile(name);
        Files.write(file.toPath(), document.toString().getBytes(StandardCharsets.UTF_8));
        return file;
    }
}
