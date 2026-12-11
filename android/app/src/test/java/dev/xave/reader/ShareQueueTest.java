package dev.xave.reader;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class ShareQueueTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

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

    @Test public void nothingSharedMeansAnEmptyQueue() throws Exception {
        assertEquals(Collections.emptyList(), new ShareQueue(folder.getRoot()).links());
    }
}
