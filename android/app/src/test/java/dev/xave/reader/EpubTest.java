package dev.xave.reader;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

public final class EpubTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    private static Document xml(byte[] bytes) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        return factory.newDocumentBuilder().parse(new ByteArrayInputStream(bytes));
    }

    private static byte[] bytes(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        for (int n = in.read(buffer); n > 0; n = in.read(buffer)) out.write(buffer, 0, n);
        return out.toByteArray();
    }

    private static List<Element> elements(Document doc, String name) {
        NodeList nodes = doc.getElementsByTagNameNS("*", name);
        List<Element> found = new ArrayList<>();
        for (int i = 0; i < nodes.getLength(); i++) found.add((Element) nodes.item(i));
        return found;
    }

    private static String chapter(String title, String body) {
        return "<?xml version='1.0' encoding='utf-8'?><html xmlns='http://www.w3.org/1999/xhtml'><head><title>" + title
            + "</title></head><body>" + body + "</body></html>";
    }

    @Test public void titlesWithControlCharactersStillMakeWellFormedContentsAndMetadata() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Epub book = new Epub(out);
        book.add("First\u0001 post", chapter("First", "<p>One</p>"), Collections.emptyMap());
        book.finish("Book\u0002");
        ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(out.toByteArray()));
        Map<String, byte[]> entries = new HashMap<>();
        for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) entries.put(entry.getName(), bytes(zip));
        assertEquals("Book", elements(xml(entries.get("OEBPS/content.opf")), "title").get(0).getTextContent());
        assertEquals("First post", elements(xml(entries.get("OEBPS/nav.xhtml")), "a").get(0).getTextContent());
    }

    @Test public void titlesWithNothingToShowGetALabel() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Epub book = new Epub(out);
        book.add("\uffff", chapter("First", "<p>One</p>"), Collections.emptyMap());
        book.add("", chapter("Second", "<p>Two</p>"), Collections.emptyMap());
        book.finish("");
        ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(out.toByteArray()));
        Map<String, byte[]> entries = new HashMap<>();
        for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) entries.put(entry.getName(), bytes(zip));
        assertEquals("Xave", elements(xml(entries.get("OEBPS/content.opf")), "title").get(0).getTextContent());
        List<String> contents = new ArrayList<>();
        for (Element link : elements(xml(entries.get("OEBPS/nav.xhtml")), "a")) contents.add(link.getTextContent());
        assertEquals(Arrays.asList("Untitled", "Untitled"), contents);
    }

    @Test public void aBookHoldsEachChapterInOrderWithItsImagesAndATableOfContents() throws Exception {
        File image = folder.newFile("0.jpg");
        Files.write(image.toPath(), new byte[]{1, 2, 3});
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Epub book = new Epub(out);
        String src = book.imageHref("0.jpg");
        String first = chapter("First", "<p>One</p><img src='" + src + "' alt=''/>");
        book.add("Fish & chips", first, Collections.singletonMap("0.jpg", image));
        String second = chapter("Second", "<p>Two</p>");
        book.add("Second", second, Collections.emptyMap());
        book.finish("Xave · 2 items");

        ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(out.toByteArray()));
        ZipEntry head = zip.getNextEntry();
        assertEquals("mimetype", head.getName());
        assertEquals(ZipEntry.STORED, head.getMethod());
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(head.getName(), bytes(zip));
        for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
            entries.put(entry.getName(), bytes(zip));
            if (entry.getName().endsWith("0.jpg")) assertEquals(ZipEntry.STORED, entry.getMethod());
        }
        assertEquals("application/epub+zip", new String(entries.get("mimetype"), StandardCharsets.US_ASCII));

        String opfPath = elements(xml(entries.get("META-INF/container.xml")), "rootfile").get(0).getAttribute("full-path");
        String dir = opfPath.contains("/") ? opfPath.substring(0, opfPath.lastIndexOf('/') + 1) : "";
        Document opf = xml(entries.get(opfPath));
        assertEquals("Xave · 2 items", elements(opf, "title").get(0).getTextContent());
        Map<String, Element> items = new HashMap<>();
        for (Element item : elements(opf, "item")) items.put(item.getAttribute("id"), item);
        List<String> spine = new ArrayList<>();
        for (Element ref : elements(opf, "itemref")) spine.add(new String(entries.get(dir + items.get(ref.getAttribute("idref")).getAttribute("href")), StandardCharsets.UTF_8));
        assertEquals(Arrays.asList(first, second), spine);

        Element picture = null, nav = null;
        for (Element item : items.values()) {
            if (item.getAttribute("href").equals(src)) picture = item;
            if (item.getAttribute("properties").equals("nav")) nav = item;
        }
        assertEquals("image/jpeg", picture.getAttribute("media-type"));
        assertArrayEquals(new byte[]{1, 2, 3}, entries.get(dir + src));

        List<String> contents = new ArrayList<>();
        for (Element link : elements(xml(entries.get(dir + nav.getAttribute("href"))), "a")) {
            contents.add(link.getTextContent());
            contents.add(new String(entries.get(dir + link.getAttribute("href")), StandardCharsets.UTF_8));
        }
        assertEquals(Arrays.asList("Fish & chips", first, "Second", second), contents);
    }
}
