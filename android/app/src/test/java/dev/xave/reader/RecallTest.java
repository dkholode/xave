package dev.xave.reader;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class RecallTest {
    @Test public void learnsRelatedTermsFromSavedPassagesAndShowsWhereANoteWasMade() throws Exception {
        File context = save("Transit", "Trains run on rails between stations.", "Locomotives run on rails between stations.");
        File history = save("History", "Steam locomotives changed shipping.");
        File[] files = {context, history};
        ReadingNotes.change(history,
            new JSONObject().put("quote", "changed shipping").put("at", 18).put("note", "Container ports"), false);
        List<Recall.Hit> hits = Recall.search(files, null, "trains", false);
        assertEquals(2, hits.size());
        assertEquals(history, hits.get(1).file);
        assertEquals(18, Recall.search(files, null, "ports", true).get(0).offset);
    }

    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    private File save(String title, String... paragraphs) throws Exception {
        File file = folder.newFile(title + ".json");
        JSONArray blocks = new JSONArray();
        for (String text : paragraphs) blocks.put(new JSONObject().put("kind", "text").put("text", text));
        DocumentFiles.writeAtomic(file, new JSONObject().put("title", title).put("blocks", blocks).toString());
        return file;
    }

    @Test public void ranksThePassageInsteadOfARepeatedSingleTermAndOpensAtItsStart() throws Exception {
        File noise = save("Other", "Redis Redis Redis Redis Redis");
        File match = save("Storage", "First.", "We migrated off Redis onto SQLite.");
        File[] files = {noise, match};
        List<Recall.Hit> hits = Recall.search(files, null, "replacing redis with sqlite", false);
        assertEquals(2, hits.size());
        assertEquals(match, hits.get(0).file);
        assertEquals(8, hits.get(0).offset);
    }

    private File commute, trails, lessons, lanes, garage, supply, baking;

    // Only Commute and Trails say "bicycle"; Lessons and Lanes use "bike" the same way in their own words.
    private void saveCyclingLibrary() throws Exception {
        commute = save("Commute", "I ride my bicycle to work most mornings.", "My bicycle chain needs oil every few weeks.");
        trails = save("Trails", "On rocky trails a bicycle saddle feels hard, so I ride standing.", "A light bicycle frame climbs well.");
        lessons = save("Lessons", "My son learned to ride a bike in the park.", "His bike chain squeaked until we added oil.");
        lanes = save("Lanes", "Protected lanes let people ride a bike to work safely.", "A bike frame made of steel lasts for decades.");
        garage = save("Garage", "The shelves hold paint cans and spare lumber.", "We finally sold the old bike with flat tires.");
        supply = save("Supply", "A broken supply chain leaves the factory waiting weeks for parts.");
        baking = save("Baking", "Knead the dough, let it rest, then bake the bread in a hot oven.");
    }

    private static List<File> found(List<Recall.Hit> hits) {
        List<File> files = new ArrayList<>();
        for (Recall.Hit hit : hits) files.add(hit.file);
        return files;
    }

    @Test public void findsAPassageInOtherWordsByHowOtherArticlesUseThemAndSkipsUnrelatedOnes() throws Exception {
        saveCyclingLibrary();
        File[] files = {commute, trails, lessons, lanes, garage, supply, baking};
        List<Recall.Hit> hits = Recall.search(files, null, "bicycle", false);
        assertEquals(new HashSet<>(Arrays.asList(commute, trails, lessons, lanes, garage)), new HashSet<>(found(hits)));
        assertEquals(new HashSet<>(Arrays.asList(commute, trails)), new HashSet<>(found(hits).subList(0, 2)));
        Recall.Hit sold = hits.get(found(hits).indexOf(garage));
        assertEquals("We finally sold the old bike with flat tires.", sold.quote);
        assertEquals(47, sold.offset);
    }

    @Test public void learnsAndForgetsWordsAsArticlesAreAddedAndRemoved() throws Exception {
        saveCyclingLibrary();
        File[] before = {commute, trails, garage, supply, baking};
        File[] after = {commute, trails, lessons, lanes, garage, supply, baking};
        assertEquals(Arrays.asList(false, true, false), Arrays.asList(
            found(Recall.search(before, null, "bicycle", false)).contains(garage),
            found(Recall.search(after, null, "bicycle", false)).contains(garage),
            found(Recall.search(before, null, "bicycle", false)).contains(garage)));
    }

    @Test public void findsANoteByMeaningAndFollowsItsEdits() throws Exception {
        saveCyclingLibrary();
        File[] files = {commute, trails, lessons, lanes, garage, supply, baking};
        String id = "0b6f6c1e-8d4a-4f0e-9a51-3c2d7e9f1a20";
        ReadingNotes.change(garage, new JSONObject().put("id", id).put("quote", "spare lumber").put("at", 32)
            .put("note", "Room for a second bike"), false);
        List<Recall.Hit> notes = Recall.search(files, null, "bicycle", true);
        assertEquals(1, notes.size());
        assertEquals("Room for a second bike", notes.get(0).note);
        assertEquals(32, notes.get(0).offset);
        ReadingNotes.change(garage, new JSONObject().put("id", id).put("quote", "spare lumber").put("at", 32)
            .put("note", "Room for a workbench"), false);
        assertTrue(Recall.search(files, null, "bicycle", true).isEmpty());
        assertEquals(1, Recall.search(files, null, "workbench", true).size());
    }

    @Test public void aDirectMatchInALongParagraphBeatsAShortRelatedPassage() throws Exception {
        saveCyclingLibrary();
        StringBuilder inventory = new StringBuilder("A bicycle and the following numbered parts belong in the workshop.");
        for (int n = 100; n < 700; n++) inventory.append(' ').append(n);
        File list = save("Inventory", inventory.toString());
        List<File> hits = found(Recall.search(new File[]{commute, trails, lessons, lanes, garage, supply, baking, list},
            null, "bicycle", false));
        assertTrue(hits.contains(garage));
        assertTrue(hits.contains(list) && hits.indexOf(list) < hits.indexOf(garage));
    }

    @Test public void replacingAnArticleAtTheSamePathUpdatesResults() throws Exception {
        File file = save("Travel", "Packed a jacket.");
        File[] files = {file};
        long saved = 1700000000000L;
        file.setLastModified(saved);
        assertEquals(1, Recall.search(files, null, "jacket", false).size());
        DocumentFiles.writeAtomic(file, new JSONObject().put("title", "Travel").put("blocks", new JSONArray()
            .put(new JSONObject().put("kind", "text").put("text", "Packed a helmet."))).toString());
        file.setLastModified(saved);
        assertTrue(Recall.search(files, null, "jacket", false).isEmpty());
        assertEquals("Packed a helmet.", Recall.search(files, null, "helmet", false).get(0).quote);
    }
}
