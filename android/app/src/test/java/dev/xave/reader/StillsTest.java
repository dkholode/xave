package dev.xave.reader;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class StillsTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();
    private File kept, image;

    @Before public void saveAnImage() throws Exception {
        kept = new File(folder.getRoot(), "cache/stills");
        image = image("article", "0.gif", 7, 8);
    }

    private File image(String article, String name, int... bytes) throws Exception {
        File file = new File(folder.getRoot(), "images/" + article + "/" + name);
        file.getParentFile().mkdirs();
        Files.write(file.toPath(), bytes(bytes));
        return file;
    }

    private static byte[] bytes(int... values) {
        byte[] bytes = new byte[values.length];
        for (int i = 0; i < values.length; i++) bytes[i] = (byte) values[i];
        return bytes;
    }

    private static byte[] read(InputStream in) throws Exception {
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        byte[] piece = new byte[3];
        try (InputStream from = in) { for (int n; (n = from.read(piece)) != -1;) all.write(piece, 0, n); }
        return all.toByteArray();
    }

    private Stills drawing(int... png) { return new Stills(kept, file -> bytes(png)); }

    /** For a still that has to be there already. */
    private Stills unable() { return new Stills(kept, file -> null); }

    @Test public void aStillIsKeptForTheNextOpeningUntilItsImageChanges() throws Exception {
        assertFalse(drawing(1).has(image));
        assertArrayEquals(bytes(1, 2, 3, 4), read(drawing(1, 2, 3, 4).open(image)));
        assertTrue(unable().has(image));
        assertArrayEquals(bytes(1, 2, 3, 4), read(unable().open(image)));

        image("article", "0.gif", 7, 8, 9);
        assertFalse("The replaced image's still was used", unable().has(image));
        assertArrayEquals(bytes(5), read(drawing(5).open(image)));
        assertEquals("The replaced image's still was left behind", 1, new File(kept, "article").list().length);
    }

    @Test public void sameNamedImagesOfTwoArticlesAndImagesOfOneArticleHaveTheirOwnStills() throws Exception {
        File second = image("article", "10.gif", 7, 8), other = image("other", "0.gif", 7, 8);
        read(drawing(1).open(image));
        read(drawing(2).open(second));
        read(drawing(3).open(other));
        assertArrayEquals(bytes(1), read(unable().open(image)));
        assertArrayEquals(bytes(2), read(unable().open(second)));
        assertArrayEquals(bytes(3), read(unable().open(other)));
    }

    @Test public void anImageThatCannotBeDrawnShowsItselfAndIsTriedAgain() throws Exception {
        assertArrayEquals(bytes(7, 8), read(unable().open(image)));
        assertFalse(unable().has(image));
        assertArrayEquals(bytes(1), read(drawing(1).open(image)));
    }

    @Test public void aStillShowsWhenThereIsNowhereToKeepIt() throws Exception {
        kept.getParentFile().mkdirs();
        // A file where the folder should be, so nothing can be written under it.
        assertTrue(kept.createNewFile());
        assertArrayEquals(bytes(1, 2), read(drawing(1, 2).open(image)));
    }

    @Test public void aStillForThePageIsDrawnOnlyOnceItIsRead() throws Exception {
        AtomicInteger drawn = new AtomicInteger();
        InputStream still = new Stills(kept, file -> { drawn.incrementAndGet(); return bytes(1, 200, 3, 4); }).later(image);
        assertEquals("Handing over a still waited for its drawing", 0, drawn.get());
        assertArrayEquals(bytes(1, 200, 3, 4), read(still));
        assertEquals(1, drawn.get());
    }

    @Test public void stillsLeaveWithTheirArticleButStayWhileUndoCanBringItBack() throws Exception {
        for (String article : new String[]{"live", "trashed", "gone"}) read(drawing(1).open(image(article, "0.gif", 7)));
        assertTrue(folder.newFolder("library").isDirectory() && folder.newFolder("trash").isDirectory());
        assertTrue(new File(folder.getRoot(), "library/live.json").createNewFile());
        assertTrue(new File(folder.getRoot(), "trash/trashed.json").createNewFile());

        unable().removeOrphans(folder.getRoot());
        String[] left = kept.list();
        java.util.Arrays.sort(left);
        assertArrayEquals(new String[]{"live", "trashed"}, left);
    }
}
