package dev.xave.reader;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class ShareQueueTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    @Test public void stoppingDuringLinkedPagesKeepsOnlyUnfinishedPostsUnlessDiscarded() throws Exception {
        String first = "https://x.com/alice/status/1", second = "https://x.com/alice/status/2";
        List<JSONObject> items = Arrays.asList(
            new JSONObject().put("url", first).put("stored", true),
            new JSONObject().put("linked", true).put("url", "https://example.org/a"),
            new JSONObject().put("url", second).put("stored", true),
            new JSONObject().put("linked", true).put("url", "https://example.org/b"),
            new JSONObject().put("linked", true).put("url", "https://example.org/c"));
        assertEquals(Collections.singletonList(first), ShareQueue.finishedPosts(items, 4, false, false));
        assertEquals(Collections.emptyList(), ShareQueue.finishedPosts(items, 5, true, false));
        assertEquals(Arrays.asList(first, second), ShareQueue.finishedPosts(items, 5, false, false));
        assertEquals(Arrays.asList(first, second), ShareQueue.finishedPosts(items, 4, false, true));
    }

    @Test public void linksWaitInTheOrderSharedAndASecondLinkToTheSamePostIsNotQueued() throws Exception {
        ShareQueue queue = new ShareQueue(folder.getRoot());
        assertTrue(queue.add("https://x.com/alice/status/1"));
        assertTrue(queue.add("https://example.substack.com/p/notes"));
        assertFalse(queue.add("https://twitter.com/alice/status/1?s=20"));
        assertEquals(Arrays.asList("https://x.com/alice/status/1", "https://example.substack.com/p/notes"), queue.links());
    }

    @Test public void removingTheLinksAnImportTriedKeepsTheOnesSharedMeanwhile() throws Exception {
        ShareQueue queue = new ShareQueue(folder.getRoot());
        queue.add("https://x.com/alice/status/1");
        queue.add("https://x.com/bob/status/2");
        queue.add("https://x.com/carol/status/3");
        queue.remove(Arrays.asList("https://x.com/alice/status/1", "https://x.com/bob/status/2"));
        assertEquals(Collections.singletonList("https://x.com/carol/status/3"), queue.links());
    }

    @Test public void aLinkThatFailsInTheBackgroundThreeTimesWaitsForXaveToOpenEvenAcrossRestarts() throws Exception {
        ShareQueue queue = new ShareQueue(folder.getRoot());
        queue.add("https://x.com/alice/status/1");
        queue.add("https://x.com/bob/status/2");
        queue.failed("https://x.com/alice/status/1");
        new ShareQueue(folder.getRoot()).failed("https://x.com/alice/status/1");
        assertEquals(Arrays.asList("https://x.com/alice/status/1", "https://x.com/bob/status/2"), new ShareQueue(folder.getRoot()).retryable());
        new ShareQueue(folder.getRoot()).failed("https://x.com/alice/status/1");
        ShareQueue reopened = new ShareQueue(folder.getRoot());
        assertEquals(Collections.singletonList("https://x.com/bob/status/2"), reopened.retryable());
        assertEquals(Arrays.asList("https://x.com/alice/status/1", "https://x.com/bob/status/2"), reopened.links());
        assertFalse(reopened.add("https://twitter.com/alice/status/1?s=20"));
    }

    @Test public void aLinkTheBackgroundCantSaveWaitsForXaveUntilXaveRemovesIt() throws Exception {
        ShareQueue queue = new ShareQueue(folder.getRoot());
        queue.add("https://example.substack.com/p/paid");
        queue.giveUp("https://example.substack.com/p/paid");
        assertEquals(Collections.emptyList(), queue.retryable());
        assertEquals(Collections.singletonList("https://example.substack.com/p/paid"), queue.links());
        queue.remove(queue.links());
        assertEquals(Collections.emptyList(), queue.links());
    }

    @Test public void sharingAWaitingLinkAgainHasTheBackgroundTryItAgain() throws Exception {
        ShareQueue queue = new ShareQueue(folder.getRoot());
        queue.add("https://x.com/alice/status/1");
        queue.giveUp("https://x.com/alice/status/1");
        assertFalse(queue.add("https://twitter.com/alice/status/1?s=20"));
        assertEquals(Collections.singletonList("https://x.com/alice/status/1"), queue.retryable());
    }

    @Test public void aLinkKeepsThePostItStoredAcrossFailedTriesAndRestartsUntilItLeaves() throws Exception {
        ShareQueue queue = new ShareQueue(folder.getRoot());
        queue.add("https://x.com/alice/status/1");
        queue.add("https://x.com/bob/status/2");
        queue.stored("https://x.com/alice/status/1", new java.io.File("post.json"));
        queue.failed("https://x.com/alice/status/1");
        queue.failed("https://x.com/alice/status/1");
        ShareQueue reopened = new ShareQueue(folder.getRoot());
        assertEquals("post.json", reopened.storedAs("https://x.com/alice/status/1"));
        assertEquals(null, reopened.storedAs("https://x.com/bob/status/2"));
        reopened.failed("https://x.com/alice/status/1");
        assertEquals(Collections.singletonList("https://x.com/bob/status/2"), reopened.retryable());
        reopened.remove(Collections.singletonList("https://x.com/alice/status/1"));
        assertFalse(reopened.add("https://x.com/bob/status/2"));
        assertTrue(reopened.add("https://x.com/alice/status/1"));
        assertEquals(null, reopened.storedAs("https://x.com/alice/status/1"));
    }

    @Test public void nothingSharedMeansAnEmptyQueue() throws Exception {
        assertEquals(Collections.emptyList(), new ShareQueue(folder.getRoot()).links());
    }
}
