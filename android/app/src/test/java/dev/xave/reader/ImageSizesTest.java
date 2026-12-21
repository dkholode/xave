package dev.xave.reader;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import java.io.File;
import java.nio.file.Files;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class ImageSizesTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    @Test public void aSizeIsKnownUntilItsImageChanges() throws Exception {
        File image = folder.newFile("0.png"), file = new File(folder.getRoot(), "sizes/a.json");
        Files.write(image.toPath(), new byte[]{1, 2, 3});
        ImageSizes sizes = new ImageSizes(file);
        assertNull(sizes.get(image, false));
        sizes.put(image, new ImageSizes.Size(640, 480, 1.25f));
        sizes.save();

        ImageSizes.Size kept = new ImageSizes(file).get(image, true);
        assertEquals(640, kept.width);
        assertEquals(480, kept.height);
        assertEquals(1.25f, kept.lift, 0);

        Files.write(image.toPath(), new byte[]{1, 2, 3, 4});
        assertNull(new ImageSizes(file).get(image, true));
    }

    @Test public void aSizeReadInTheDarkThemeIsMeasuredAgainForTheLightOne() throws Exception {
        File image = folder.newFile("0.png");
        ImageSizes sizes = new ImageSizes(new File(folder.getRoot(), "a.json"));
        sizes.put(image, new ImageSizes.Size(640, 480, 0));
        assertNotNull(sizes.get(image, false));
        assertNull(sizes.get(image, true));
    }
}
