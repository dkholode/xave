package dev.xave.reader;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;

final class LocalImport {
    /** A PDF that can't save however often it's tried. Its message is shown as the reason. */
    static final class Unsavable extends java.io.IOException {
        Unsavable(String reason) { super(reason); }
    }

    static File selection(Context context, String text) throws Exception {
        String title = text.split("\n", 2)[0];
        if (title.length() > 90) title = title.substring(0, 90) + "…";
        JSONArray blocks = new JSONArray();
        for (String paragraph : text.split("\\n\\s*\\n")) {
            if (!paragraph.trim().isEmpty()) blocks.put(new JSONObject().put("kind", "text").put("text", paragraph.trim()));
        }
        return publish(article(context), title, "", blocks);
    }

    static boolean isPdf(String url) {
        if (!ReaderDocument.capturable(url)) return false;
        String path = Uri.parse(url).getPath();
        return path != null && (path.toLowerCase(java.util.Locale.ROOT).endsWith(".pdf")
            || "arxiv.org".equalsIgnoreCase(Uri.parse(url).getHost()) && path.startsWith("/pdf/"));
    }

    static File remotePdf(Context context, String url) throws Exception {
        HttpURLConnection connection = (HttpURLConnection)new URL(url).openConnection();
        connection.setReadTimeout(20000);
        connection.setConnectTimeout(10000);
        // Other saves wait behind this one, so a server that trickles bytes can't hold them up for good.
        long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(3);
        try (InputStream stream = open(connection)) {
            return pdf(context, stream, Uri.parse(url).getLastPathSegment(), url, deadline);
        } finally { connection.disconnect(); }
    }

    /** getInputStream throws the same exception for every error status, so the status is read first. */
    private static InputStream open(HttpURLConnection connection) throws java.io.IOException {
        int status = connection.getResponseCode();
        if (status >= 400 && !CaptureJob.busySite(status)) throw new Unsavable("PDF returned error " + status + ".");
        return connection.getInputStream();
    }

    static File pdf(Context context, InputStream stream, String title, String source) throws Exception {
        return pdf(context, stream, title, source, Long.MAX_VALUE);
    }

    /** deadline, a System.nanoTime value, bounds reading the file. */
    private static File pdf(Context context, InputStream stream, String title, String source, long deadline) throws Exception {
        File sourceFile = File.createTempFile("paper", ".pdf", context.getCacheDir());
        File article = article(context);
        File images = DocumentFiles.images(article);
        JSONArray blocks = new JSONArray();
        try {
            try (OutputStream out = Files.newOutputStream(sourceFile.toPath())) {
                byte[] buffer = new byte[32768];
                int total = 0;
                for (int read; (read = stream.read(buffer)) != -1;) {
                    if ((total += read) > 64 * 1024 * 1024) throw new Unsavable("PDF is over 64 MB.");
                    if (System.nanoTime() > deadline) throw new java.io.IOException("PDF took too long");
                    out.write(buffer, 0, read);
                }
            }
            try (ParcelFileDescriptor fd = ParcelFileDescriptor.open(sourceFile, ParcelFileDescriptor.MODE_READ_ONLY);
                    PdfRenderer pdf = renderer(fd)) {
                if (pdf.getPageCount() < 1 || pdf.getPageCount() > 250) throw new Unsavable("PDF needs 1–250 pages.");
                images.mkdirs();
                for (int i = 0; i < pdf.getPageCount(); i++) {
                    try (PdfRenderer.Page page = pdf.openPage(i)) {
                        float scale = Math.min(1600f / page.getWidth(), 2200f / page.getHeight());
                        int width = Math.max(1, Math.round(page.getWidth() * scale));
                        int height = Math.max(1, Math.round(page.getHeight() * scale));
                        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                        String name = i + ".jpg";
                        try (OutputStream out = Files.newOutputStream(new File(images, name).toPath())) {
                            bitmap.eraseColor(Color.WHITE);
                            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 91, out)) throw new java.io.IOException();
                        } finally { bitmap.recycle(); }
                        JSONObject block = new JSONObject().put("kind", "image").put("file", name)
                            .put("width", width).put("height", height).put("text", "Page " + (i + 1));
                        if (Build.VERSION.SDK_INT >= 35) {
                            StringBuilder content = new StringBuilder();
                            for (android.graphics.pdf.content.PdfPageTextContent part : page.getTextContents())
                                content.append(part.getText()).append('\n');
                            block.put("pageText", content.toString().trim());
                        }
                        blocks.put(block);
                    }
                }
            }
            return publish(article, title == null ? "Saved PDF" : title, source, blocks);
        } catch (Exception e) {
            DocumentFiles.delete(article);
            throw e;
        } finally { sourceFile.delete(); }
    }

    private static PdfRenderer renderer(ParcelFileDescriptor fd) throws Unsavable {
        try { return new PdfRenderer(fd); }
        catch (java.io.IOException | SecurityException e) { throw new Unsavable("PDF is locked or can't be read."); }
    }

    private static File article(Context context) {
        File library = new File(context.getFilesDir(), "library");
        library.mkdirs();
        return new File(library, UUID.randomUUID() + ".json");
    }

    private static File publish(File article, String title, String source, JSONArray blocks) throws Exception {
        JSONObject doc = new JSONObject().put("title", title).put("source", source).put("blocks", blocks).put("schemaVersion", 2);
        String body = doc.toString();
        if (body.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 8 * 1024 * 1024) throw new java.io.IOException();
        synchronized (DocumentFiles.changing) {
            DocumentFiles.writeSummary(article, doc);
            DocumentFiles.writeAtomic(article, body);
        }
        return article;
    }
}
