package dev.xave.reader;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * An EPUB 3 book written one chapter at a time, so a long selection never sits in memory whole. Chapter n's images live
 * under images/n/, named as the article names them.
 */
final class Epub {
    private static final String MIMETYPE = "application/epub+zip";
    private final ZipOutputStream zip;
    private final List<String> titles = new ArrayList<>();
    private final StringBuilder manifest = new StringBuilder();

    Epub(OutputStream out) throws IOException {
        zip = new ZipOutputStream(out);
        // Readers find the type in the first entry, stored uncompressed.
        byte[] type = MIMETYPE.getBytes(StandardCharsets.US_ASCII);
        zip.putNextEntry(stored("mimetype", new ByteArrayInputStream(type)));
        zip.write(type);
        zip.closeEntry();
        write("META-INF/container.xml", "<?xml version='1.0' encoding='utf-8'?><container version='1.0' xmlns='urn:oasis:names:tc:opendocument:xmlns:container'>"
            + "<rootfiles><rootfile full-path='OEBPS/content.opf' media-type='application/oebps-package+xml'/></rootfiles></container>");
    }

    /** Where the next chapter added refers to its image name. */
    String imageHref(String name) {
        return "images/" + (titles.size() + 1) + "/" + name;
    }

    /** images are the files the chapter's XHTML names through imageHref, by name. */
    void add(String title, String xhtml, Map<String, File> images) throws IOException {
        String href = imageHref("");
        int number = titles.size() + 1;
        for (Map.Entry<String, File> image : images.entrySet()) {
            // Read twice rather than held in memory, since an AVIF redrawn as a PNG can be over 100 MB.
            try (InputStream in = Files.newInputStream(image.getValue().toPath())) {
                zip.putNextEntry(media("OEBPS/" + href + image.getKey(), in));
            }
            Files.copy(image.getValue().toPath(), zip);
            zip.closeEntry();
            manifest.append("<item id='image-").append(number).append('-').append(ReaderDocument.escape(image.getKey()).replace('.', '-'))
                .append("' href='").append(ReaderDocument.escape(href + image.getKey())).append("' media-type='")
                .append(ReaderDocument.fileType(image.getKey())).append("'/>");
        }
        write("OEBPS/item-" + number + ".xhtml", xhtml);
        manifest.append("<item id='item-").append(number).append("' href='item-").append(number).append(".xhtml' media-type='application/xhtml+xml'/>");
        // An empty title, or one made only of characters XML can't hold, would leave an empty link in the contents.
        String shown = ReaderDocument.xmlText(title);
        titles.add(shown.trim().isEmpty() ? "Untitled" : shown);
    }

    /** Writes the book's list of contents and closes its zip, leaving the stream for the caller to close. */
    void finish(String title) throws IOException {
        title = ReaderDocument.xmlText(title);
        if (title.trim().isEmpty()) title = "Xave";
        StringBuilder spine = new StringBuilder(), contents = new StringBuilder();
        for (int i = 1; i <= titles.size(); i++) {
            spine.append("<itemref idref='item-").append(i).append("'/>");
            contents.append("<li><a href='item-").append(i).append(".xhtml'>").append(ReaderDocument.escape(titles.get(i - 1))).append("</a></li>");
        }
        write("OEBPS/nav.xhtml", "<?xml version='1.0' encoding='utf-8'?><!DOCTYPE html><html xmlns='http://www.w3.org/1999/xhtml' xmlns:epub='http://www.idpf.org/2007/ops'>"
            + "<head><title>" + ReaderDocument.escape(title) + "</title></head><body><nav epub:type='toc'><h1>Contents</h1><ol>" + contents + "</ol></nav></body></html>");
        write("OEBPS/content.opf", "<?xml version='1.0' encoding='utf-8'?><package xmlns='http://www.idpf.org/2007/opf' version='3.0' unique-identifier='id'>"
            + "<metadata xmlns:dc='http://purl.org/dc/elements/1.1/'><dc:identifier id='id'>urn:uuid:" + UUID.randomUUID() + "</dc:identifier>"
            + "<dc:title>" + ReaderDocument.escape(title) + "</dc:title><dc:language>" + Locale.getDefault().toLanguageTag() + "</dc:language>"
            + "<meta property='dcterms:modified'>" + Instant.now().truncatedTo(ChronoUnit.SECONDS) + "</meta></metadata>"
            + "<manifest><item id='nav' href='nav.xhtml' media-type='application/xhtml+xml' properties='nav'/>" + manifest + "</manifest>"
            + "<spine>" + spine + "</spine></package>");
        zip.finish();
    }

    /** The entry for an image or clip. Every format but SVG is compressed already, so compressing it again takes long and saves nothing. */
    static ZipEntry media(String name, InputStream in) throws IOException {
        return name.endsWith(".svg") ? new ZipEntry(name) : stored(name, in);
    }

    private static ZipEntry stored(String name, InputStream in) throws IOException {
        CRC32 crc = new CRC32();
        long size = 0;
        byte[] buffer = new byte[65536];
        for (int n; (n = in.read(buffer)) != -1; size += n) crc.update(buffer, 0, n);
        ZipEntry entry = new ZipEntry(name);
        entry.setMethod(ZipEntry.STORED);
        entry.setSize(size);
        entry.setCrc(crc.getValue());
        return entry;
    }

    private void write(String name, String text) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(text.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }
}
