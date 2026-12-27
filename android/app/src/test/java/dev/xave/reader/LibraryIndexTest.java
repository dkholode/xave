package dev.xave.reader;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class LibraryIndexTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();
    private final LibraryIndex index = new LibraryIndex();

    private File save(String title, String text) throws Exception {
        File article = new File(folder.getRoot(), "a.json");
        JSONObject doc = new JSONObject().put("title", title).put("source", "https://example.org/a")
            .put("blocks", new JSONArray().put(new JSONObject().put("kind", "text").put("text", text)));
        DocumentFiles.writeAtomic(article, doc.toString());
        DocumentFiles.writeSummary(article, doc);
        return article;
    }

    @Test public void aSearchSeesAnItemAsItIsNow() throws Exception {
        File article = save("Cats", "They sleep.");
        assertEquals("They sleep.", index.find(article, "sleep"));
        assertEquals("Cats", index.summary(article).getString("title"));
        save("Cats and dogs", "They sleep and bark.");
        assertEquals("They sleep and bark.", index.find(article, "bark"));
        assertEquals("Cats and dogs", index.summary(article).getString("title"));
    }

    @Test public void anItemMatchesByTitleOrSiteButNotAcrossThem() throws Exception {
        File article = save("Why Cats Sleep", "Nine lives.");
        assertTrue(index.titled(article, "cats sleep"));
        assertTrue(index.titled(article, "Example.org"));
        assertFalse(index.titled(article, "sleep example"));
        assertFalse(index.titled(article, "nine lives"));
    }

    @Test public void anItemWithNoSummaryYetHasNone() throws Exception {
        File article = save("Cats", "They sleep.");
        Files.delete(new File(article + ".meta").toPath());
        assertNull(index.summary(article));
        assertFalse(index.titled(article, "cats"));
    }

    @Test public void aDeletedItemIsNotSearchedUntilItIsRestored() throws Exception {
        File library = folder.newFolder("library"), article = new File(library, "a.json");
        Files.move(save("Cats", "They sleep.").toPath(), article.toPath());
        assertEquals("They sleep.", index.find(article, "sleep"));
        File trashed = DocumentFiles.trash(article);
        assertThrows(Exception.class, () -> index.find(article, "sleep"));
        DocumentFiles.untrash(trashed, library);
        assertEquals("They sleep.", index.find(article, "sleep"));
    }

    @Test public void textTooLongToKeepIsStillSearched() throws Exception {
        LibraryIndex index = new LibraryIndex(8_000_000);
        char[] filler = new char[7_900_000];
        java.util.Arrays.fill(filler, 'x');
        File article = save("Long", new String(filler) + " needle " + new String(filler, 0, 200_000));
        for (int i = 0; i < 2; i++) assertEquals(true, index.find(article, "needle").contains("needle"));
    }

    private static Set<String> set(String... keys) { return new HashSet<>(Arrays.asList(keys)); }

    /** An article opened from the post at x.com/demo/status/1 through t.co/abc. */
    private File saveLinked() throws Exception {
        File article = new File(folder.getRoot(), "a.json");
        DocumentFiles.writeAtomic(article, new JSONObject().put("title", "Cats").put("source", "https://example.org/a")
            .put("linkedFrom", "https://t.co/abc").put("fromPosts", new JSONArray().put("https://x.com/demo/status/1"))
            .put("blocks", new JSONArray()).toString());
        return article;
    }

    @Test public void anItemAnswersToItsShortLinkOnlyWhenAsked() throws Exception {
        File article = saveLinked();
        for (int i = 0; i < 2; i++) {
            assertEquals(set("example.org/a", "status:1"), index.keys(article, false));
            assertEquals(set("example.org/a", "status:1", "t.co/abc"), index.keys(article, true));
        }
    }

    @Test public void anItemAnswersToAPostItStartsStandingInFor() throws Exception {
        File article = save("Cats", "They sleep.");
        assertEquals(set("example.org/a"), index.keys(article, false));
        DocumentFiles.addFromPost(article, "https://x.com/demo/status/22");
        assertEquals(set("example.org/a", "status:22"), index.keys(article, false));
    }

    @Test public void aSummaryRewrittenAtTheSameLengthGivesItsNewLink() throws Exception {
        File article = save("Cats", "They sleep."), meta = new File(article + ".meta");
        assertEquals(set("example.org/a"), index.keys(article, false));
        JSONObject summary = new JSONObject(index.summary(article).toString()).put("source", "https://example.org/b");
        long length = meta.length();
        DocumentFiles.writeAtomic(meta, summary.toString());
        assertEquals(length, meta.length());
        assertTrue(meta.setLastModified(meta.lastModified() + 5000));
        assertEquals(set("example.org/b"), index.keys(article, false));
    }

    @Test public void anOldOrUnreadableSummaryIsRebuiltForItsLinks() throws Exception {
        File article = saveLinked(), meta = new File(article + ".meta");
        for (String stored : new String[]{"{\"title\":\"Cats\",\"source\":\"https://example.org/old\",\"version\":2}", "{\"title\":"}) {
            DocumentFiles.writeAtomic(meta, stored);
            assertEquals(set("example.org/a", "status:1", "t.co/abc"), index.keys(article, true));
            assertEquals("https://example.org/a", index.summary(article).getString("source"));
        }
    }

    @Test public void aDeletedItemAnswersToNoLinkUntilItIsRestored() throws Exception {
        File library = folder.newFolder("library"), article = new File(library, "a.json");
        Files.move(save("Cats", "They sleep.").toPath(), article.toPath());
        assertEquals(set("example.org/a"), index.keys(article, false));
        File trashed = DocumentFiles.trash(article);
        assertThrows(Exception.class, () -> index.keys(article, false));
        DocumentFiles.untrash(trashed, library);
        assertEquals(set("example.org/a"), index.keys(article, false));
    }
}
