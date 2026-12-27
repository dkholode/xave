package dev.xave.reader;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class HighlightsTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    private static JSONObject doc(String title, String source) throws Exception {
        return new JSONObject().put("title", title).put("source", source).put("blocks", new JSONArray());
    }

    private static JSONObject highlight(String quote, int at) throws Exception {
        return new JSONObject().put("quote", quote).put("at", at);
    }

    private static List<String> quotes(JSONObject group) {
        List<String> quotes = new ArrayList<>();
        JSONArray highlights = group.optJSONArray("highlights");
        for (int i = 0; i < highlights.length(); i++) quotes.add(highlights.optJSONObject(i).optString("quote"));
        return quotes;
    }

    private static JSONObject quoting(JSONObject group, String quote) {
        JSONArray highlights = group.optJSONArray("highlights");
        for (int i = 0; i < highlights.length(); i++) {
            if (quote.equals(highlights.optJSONObject(i).optString("quote"))) return highlights.optJSONObject(i);
        }
        return null;
    }

    private static String id(JSONObject group, String quote) {
        return quoting(group, quote).optString("id");
    }

    @Test public void aSelectionAcrossAParagraphBreakQuotesTheArticlesOwnText() throws Exception {
        JSONObject anchor = Highlights.anchor("First paragraph.\n\nSecond one here.", "paragraph.\nSecond one", 0);
        assertEquals("paragraph.\n\nSecond one", anchor.getString("quote"));
        assertEquals(6, anchor.getInt("at"));
        assertEquals("First ", anchor.getString("prefix"));
        assertEquals(" here.", anchor.getString("suffix"));
    }

    @Test public void linesTheReaderShowsAroundTheArticleAreDroppedFromASelection() throws Exception {
        String passages = "Body starts here.\n\nAnd continues.";
        JSONObject anchor = Highlights.anchor(passages,
            "The Title\nPost · Open original\nBody starts here.\nAnd continues.\nA photo caption", 0);
        assertEquals(passages, anchor.getString("quote"));
        assertEquals(0, anchor.getInt("at"));
    }

    @Test public void tableCellsSelectedWithTabsMatchTheCellSeparator() throws Exception {
        JSONObject anchor = Highlights.anchor("Prices:\n\nApple · 1\nPear · 2", "Apple\t1\nPear\t2", 0);
        assertEquals("Apple · 1\nPear · 2", anchor.getString("quote"));
        assertEquals(9, anchor.getInt("at"));
        assertEquals("Prices:\n\n", anchor.getString("prefix"));
    }

    @Test public void aRepeatedSelectionGoesToTheRepeatNearestTheReadingPosition() throws Exception {
        String passages = "Yes. Middle text. Yes.";
        assertEquals(18, Highlights.anchor(passages, "Yes.", 0.9f).getInt("at"));
        assertEquals(0, Highlights.anchor(passages, "Yes.", 0.1f).getInt("at"));
    }

    @Test public void aSelectionChromiumCutShortStillMatches() throws Exception {
        StringBuilder passages = new StringBuilder();
        for (int i = 0; i < 400; i++) passages.append("w").append(i).append(' ');
        String selected = passages.substring(0, 1000) + "…";
        JSONObject anchor = Highlights.anchor(passages.toString(), selected, 0);
        assertEquals(passages.substring(0, 1000).trim(), anchor.getString("quote"));
        assertEquals(0, anchor.getInt("at"));
    }

    @Test public void textNotInTheArticleCantBePlaced() {
        assertNull(Highlights.anchor("Some article text.", "Nothing like this", 0.5f));
        assertNull(Highlights.anchor("Some article text.", " \n\t", 0.5f));
    }

    @Test public void aRefreshedArticleFindsTheHighlightByTheTextAroundIt() throws Exception {
        // Saved on "Intro. Cats purr. Dogs bark. Cats purr. End.", on the second "Cats purr."
        JSONObject saved = highlight("Cats purr.", 29).put("prefix", "Dogs bark. ").put("suffix", " End.");
        String refreshed = "A new opening line.\n\nIntro. Cats purr. Dogs bark. Cats purr. End.";
        assertEquals(50, Highlights.resolve(refreshed, saved));
    }

    @Test public void aQuoteWhoseSpacingChangedStillResolvesAndADeletedOneDoesNot() throws Exception {
        JSONObject saved = highlight("one\n\ntwo", 0).put("prefix", "").put("suffix", " three");
        String passages = "one\ntwo three";
        assertEquals(0, Highlights.resolve(passages, saved));
        assertEquals(7, Highlights.end(passages, 0, saved));
        assertEquals(-1, Highlights.resolve("Something else entirely.", saved));
    }

    @Test public void sharedTextQuotesThePassageWithItsNoteTitleAndLink() throws Exception {
        JSONObject group = new JSONObject().put("title", "Title").put("source", "https://x.com/a/status/1");
        assertEquals("\"Passage.\"\n\nMy note.\n\nTitle\nhttps://x.com/a/status/1",
            Highlights.shareText(group, new JSONObject().put("quote", "Passage.").put("note", "My note.")));
        JSONObject thread = new JSONObject().put("title", "Passage. And the rest of the first post")
            .put("detail", "@writer · 3 posts").put("source", "https://x.com/writer/status/2");
        assertEquals("\"Passage.\"\n\n@writer\nhttps://x.com/writer/status/2",
            Highlights.shareText(thread, new JSONObject().put("quote", "Passage.")));
        assertEquals("\"Passage.\"\n\n@writer\nhttps://x.com/writer/status/2",
            Highlights.shareText(new JSONObject(thread.toString()).put("detail", "@writer · 3 posts · 4 min"), new JSONObject().put("quote", "Passage.")));
        assertEquals("\"Passage.\"\n\nLocal file",
            Highlights.shareText(new JSONObject().put("title", "Local file").put("source", ""), new JSONObject().put("quote", "Passage.")));
        char[] title = new char[130];
        Arrays.fill(title, 'x');
        char[] cut = new char[119];
        Arrays.fill(cut, 'x');
        assertEquals("\"Passage.\"\n\n" + new String(cut) + "…",
            Highlights.shareText(new JSONObject().put("title", new String(title)), new JSONObject().put("quote", "Passage.")));
    }

    @Test public void severalHighlightsShareUnderOneTitleWithTheLinkAtTheEnd() throws Exception {
        JSONObject group = new JSONObject().put("title", "On cats").put("detail", "example.com · Article").put("source", "https://example.com/cats");
        assertEquals("On cats\n\n\"Cats purr.\"\nNote: Mine does.\n\n\"Dogs bark.\"\n\nhttps://example.com/cats",
            Highlights.shareText(group, Arrays.asList(new JSONObject().put("quote", "Cats purr.").put("note", "Mine does."),
                new JSONObject().put("quote", "Dogs bark."))));
        assertEquals("\"Cats purr.\"\n\nOn cats\nhttps://example.com/cats",
            Highlights.shareText(group, Arrays.asList(new JSONObject().put("quote", "Cats purr."))));
    }

    @Test public void aFigureSharesItsCaptionUnquotedOrNothingWhenItHasNone() throws Exception {
        JSONObject group = new JSONObject().put("title", "Title").put("source", "https://example.com/a");
        assertEquals("Chart of skills per week\n\nMy note\n\nTitle\nhttps://example.com/a", Highlights.shareText(group,
            new JSONObject().put("kind", "figure").put("quote", "Chart of skills per week").put("note", "My note")));
        assertEquals("Title\nhttps://example.com/a", Highlights.shareText(group, new JSONObject().put("kind", "figure").put("quote", "")));
        assertEquals("Title\n\n[Figure] Chart\nNote: Why\n\n[Figure]\n\n\"Passage.\"\n\nhttps://example.com/a",
            Highlights.shareText(group, Arrays.asList(new JSONObject().put("kind", "figure").put("quote", "Chart").put("note", "Why"),
                new JSONObject().put("kind", "figure").put("quote", ""), new JSONObject().put("quote", "Passage."))));
    }

    @Test public void highlightingAPassageAgainFindsTheOneAlreadySaved() throws Exception {
        File dir = Highlights.dir(folder.getRoot());
        JSONObject cats = doc("On cats", "https://example.com/cats");
        Highlights.add(dir, cats, "a.json", highlight("purr", 10).put("note", "Loud"));
        Highlights.add(dir, cats, "a.json", highlight("purr", 40));
        JSONObject group = Highlights.group(dir, cats, "a.json");

        assertEquals("Loud", Highlights.same(group, highlight("purr", 10)).optString("note"));
        assertNull(Highlights.same(group, highlight("purr", 25)));
        assertNull(Highlights.same(group, highlight("pur", 10)));
        assertNull(Highlights.same(null, highlight("purr", 10)));
    }

    @Test public void aFigureKeepsItsOwnCopyOfTheImageUntilItIsRemoved() throws Exception {
        File dir = Highlights.dir(folder.getRoot());
        File images = folder.newFolder("images", "article");
        File chart = new File(images, "7.png");
        Files.write(chart.toPath(), new byte[]{1, 2});
        File photo = new File(images, "3.png");
        Files.write(photo.toPath(), new byte[]{3});
        JSONObject cats = doc("On cats", "https://example.com/cats");
        String name = Highlights.addFigure(dir, cats, "a.json", new JSONObject().put("kind", "figure").put("file", "7.png").put("quote", "Chart").put("at", 4), chart);
        assertEquals(name, Highlights.addFigure(dir, cats, "a.json", new JSONObject().put("kind", "figure").put("file", "3.png").put("quote", "").put("at", -1), photo));
        Highlights.add(dir, cats, "a.json", highlight("Text", 0));
        Files.delete(chart.toPath());

        JSONObject group = Highlights.group(dir, cats, "a.json");
        File first = Highlights.image(dir, name, quoting(group, "Chart"));
        File second = Highlights.image(dir, name, quoting(group, ""));
        assertArrayEquals(new byte[]{1, 2}, Files.readAllBytes(first.toPath()));
        assertArrayEquals(new byte[]{3}, Files.readAllBytes(second.toPath()));
        assertNull(Highlights.image(dir, name, quoting(group, "Text")));

        Highlights.remove(dir, name, id(group, "Chart"));
        assertFalse(first.exists());
        assertTrue(second.exists());
        Highlights.remove(dir, name, id(group, "Text"));
        Highlights.remove(dir, name, id(group, ""));
        assertFalse(new File(dir, name).exists());
        assertFalse(second.getParentFile().exists());
    }

    @Test public void findStepsPastCopiesInTheTitleCaptionsAndLinksAboveAHighlight() throws Exception {
        JSONObject doc = new JSONObject().put("title", "Cats and cats").put("blocks", new JSONArray()
            .put(new JSONObject().put("kind", "text").put("text", "Intro cats."))
            .put(new JSONObject().put("kind", "image").put("file", "1.png").put("text", "Two cats"))
            .put(new JSONObject().put("kind", "link").put("url", "https://example.com").put("text", "More cats"))
            .put(new JSONObject().put("kind", "text").put("text", "Here cats sit.")));
        String passages = Passages.text(doc);
        assertEquals(5, Highlights.findSteps(doc, passages, passages.indexOf("cats sit"), null, "cats"));
        assertEquals(3, Highlights.findSteps(doc, passages, passages.indexOf("Here"), "1.png", "cats"));
    }

    @Test public void aQuoteThatStartsWithTheCellSeparatorEndsWhereItsTextDoes() throws Exception {
        assertEquals(4, Highlights.end("q · ", 2, highlight("· ", 2)));
    }

    private File unpacked(String name, JSONObject group) throws Exception {
        File from = new File(folder.getRoot(), "unpacked");
        from.mkdirs();
        Files.write(new File(from, name).toPath(), group.toString().getBytes("UTF-8"));
        return from;
    }

    @Test public void twoFiguresNamingOneImageInABackupRestoreOnlyOne() throws Exception {
        File from = unpacked("x.json", new JSONObject().put("source", "https://example.com/a").put("highlights", new JSONArray()
            .put(new JSONObject().put("kind", "figure").put("id", "one").put("image", "0.png"))
            .put(new JSONObject().put("kind", "figure").put("id", "two").put("image", "0.png"))));
        new File(from, "x").mkdirs();
        Files.write(new File(new File(from, "x"), "0.png").toPath(), new byte[]{5});
        File dir = Highlights.dir(folder.getRoot());
        Highlights.merge(dir, from, Arrays.asList("x.json"));

        assertEquals(1, Highlights.groups(dir).get(0).getJSONArray("highlights").length());
        assertEquals(1, Highlights.figures(dir, "x.json").list().length);
    }

    @Test public void restoredHighlightsOfAnArticleWithoutASourceJoinItsHighlightsHere() throws Exception {
        File dir = Highlights.dir(folder.getRoot());
        Highlights.add(dir, doc("Local PDF", ""), "a.json", highlight("One", 0));
        File from = unpacked("other.json", new JSONObject().put("source", "").put("article", "a.json")
            .put("highlights", new JSONArray().put(highlight("Two", 5).put("id", "theirs"))));
        Highlights.merge(dir, from, Arrays.asList("other.json"));

        List<JSONObject> groups = Highlights.groups(dir);
        assertEquals(1, groups.size());
        assertEquals(Arrays.asList("One", "Two"), quotes(groups.get(0)));
    }

    @Test public void restoredFilesOfOnePostJoinEachOther() throws Exception {
        File dir = Highlights.dir(folder.getRoot());
        Highlights.add(dir, doc("Elsewhere", "https://x.com/ann/status/1"), "a.json", highlight("Mine", 0));
        File from = unpacked("one.json", new JSONObject().put("source", "https://x.com/bob/status/9")
            .put("highlights", new JSONArray().put(highlight("One", 0).put("id", "one"))));
        unpacked("two.json", new JSONObject().put("source", "https://twitter.com/bob/status/9")
            .put("highlights", new JSONArray().put(highlight("One", 0).put("id", "one")).put(highlight("Two", 5).put("id", "two"))));
        unpacked("again.json", new JSONObject().put("source", "https://x.com/bob/status/9")
            .put("highlights", new JSONArray().put(highlight("One", 0).put("id", "one"))));
        unpacked("three.json", new JSONObject().put("source", "https://x.com/bob/status/9")
            .put("highlights", new JSONArray().put(highlight("Three", 9).put("id", "three"))));
        Highlights.merge(dir, from, Arrays.asList("one.json", "two.json", "again.json", "three.json"));

        assertEquals(2, Highlights.groups(dir).size());
        assertEquals(Arrays.asList("One", "Two", "Three"), quotes(Highlights.group(dir, doc("Bob", "https://x.com/bob/status/9"), "b.json")));
    }

    @Test public void aRestoreWithAnUnreadableFileAddsNoHighlights() throws Exception {
        File from = unpacked("good.json", new JSONObject().put("source", "https://example.com/a")
            .put("highlights", new JSONArray().put(highlight("One", 0).put("id", "one"))));
        Files.write(new File(from, "bad.json").toPath(), "{".getBytes("UTF-8"));
        File dir = Highlights.dir(folder.getRoot());
        try {
            Highlights.merge(dir, from, Arrays.asList("good.json", "bad.json"));
            throw new AssertionError("An unreadable file should fail the restore");
        } catch (org.json.JSONException expected) { }
        assertTrue(Highlights.groups(dir).isEmpty());
    }

    @Test(expected = IllegalArgumentException.class)
    public void aFigureOfAClipIsRefused() throws Exception {
        File clip = folder.newFile("1.mp4");
        Highlights.addFigure(Highlights.dir(folder.getRoot()), doc("On cats", ""), "a.json", new JSONObject().put("kind", "figure"), clip);
    }

    @Test public void findLooksForAQuotesOpeningWordsAndCountsRepeatsBeforeIt() {
        assertEquals("First line", Highlights.findable("  First line\n\nSecond line"));
        assertEquals("Many words in a sentence that runs on well past the sixty",
            Highlights.findable("Many words in a sentence that runs on well past the sixty character limit for Find"));
        assertEquals(3, Highlights.occurrences("Yes, yes. YES", "yes"));
        assertEquals(0, Highlights.occurrences("Anything", ""));
    }

    @Test public void highlightsFollowAnArticleThroughARecaptureAndLeaveWithTheirLast() throws Exception {
        File dir = Highlights.dir(folder.getRoot());
        JSONObject cats = doc("On cats", "https://example.com/cats");
        String name = Highlights.add(dir, cats, "a.json", highlight("b", 10));
        assertEquals(name, Highlights.add(dir, cats, "b.json", highlight("a", 2)));
        JSONObject local = doc("Local", "");
        assertNotEquals(name, Highlights.add(dir, local, "c.json", highlight("c", 0)));
        assertNull(Highlights.group(dir, local, "d.json"));

        JSONObject group = Highlights.group(dir, cats, "b.json");
        assertEquals(name, group.getString("name"));
        assertEquals("b.json", group.getString("article"));
        assertEquals("On cats", group.getString("title"));

        Highlights.setNote(dir, name, id(group, "b"), "Why");
        assertEquals("Why", quoting(Highlights.group(dir, cats, "b.json"), "b").getString("note"));
        Highlights.setNote(dir, name, id(group, "b"), "");
        assertFalse(quoting(Highlights.group(dir, cats, "b.json"), "b").has("note"));

        Highlights.remove(dir, name, id(group, "a"));
        assertEquals(Arrays.asList("b"), quotes(Highlights.group(dir, cats, "b.json")));
        Highlights.remove(dir, name, id(group, "b"));
        assertFalse(new File(dir, name).exists());
        assertNull(Highlights.group(dir, cats, "b.json"));
        assertEquals(1, Highlights.groups(dir).size());
    }

    @Test public void groupsListMostRecentlyHighlightedFirstInReadingOrder() throws Exception {
        File dir = folder.newFolder("notes");
        JSONArray older = new JSONArray()
            .put(new JSONObject().put("id", "x").put("quote", "x").put("at", 50).put("created", 100))
            .put(new JSONObject().put("id", "y").put("quote", "y").put("at", -1).put("created", 300))
            .put(new JSONObject().put("id", "z").put("quote", "z").put("at", 5).put("created", 50))
            .put(new JSONObject().put("id", "w").put("quote", "w").put("at", -1).put("created", 60));
        DocumentFiles.writeAtomic(new File(dir, "first.json"), new JSONObject().put("title", "First").put("highlights", older).toString());
        JSONArray newer = new JSONArray().put(new JSONObject().put("id", "v").put("quote", "v").put("at", 0).put("created", 200));
        DocumentFiles.writeAtomic(new File(dir, "second.json"), new JSONObject().put("title", "Second").put("highlights", newer).toString());
        DocumentFiles.writeAtomic(new File(dir, "broken.json"), "not json");

        List<JSONObject> groups = Highlights.groups(dir);
        assertEquals(2, groups.size());
        assertEquals("first.json", groups.get(0).getString("name"));
        assertEquals(Arrays.asList("z", "x", "w", "y"), quotes(groups.get(0)));
        assertEquals("second.json", groups.get(1).getString("name"));
    }

    @Test public void highlightsFollowAPostSavedFromAnotherLinkToIt() throws Exception {
        File dir = Highlights.dir(folder.getRoot());
        String name = Highlights.add(dir, doc("On cats", "https://example.com/cats"), "a.json", highlight("a", 2));
        JSONObject again = doc("On cats", "https://example.com/cats?utm_source=mail");
        assertEquals(name, Highlights.group(dir, again, "b.json").getString("name"));
        assertEquals(name, Highlights.add(dir, again, "b.json", highlight("b", 10)));
        assertNull(Highlights.group(dir, doc("On dogs", "https://example.com/dogs"), "c.json"));
    }
}
