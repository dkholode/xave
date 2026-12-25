package dev.xave.reader;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.fail;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

public final class UpdateJobTest {
    private static final String ONE_POST = "<rss><channel><item><link>https://example.org/a</link></item></channel></rss>";
    private ServerSocket server;
    private String address;
    private volatile String body = ONE_POST, etag, modified;

    @Before public void serve() throws Exception {
        server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        address = "http://127.0.0.1:" + server.getLocalPort() + "/feed";
        new Thread(() -> {
            while (!server.isClosed()) try (Socket socket = server.accept()) { answer(socket); } catch (IOException closed) { }
        }).start();
    }

    @After public void stop() throws Exception { server.close(); }

    /** Answers 304 only to the validator it gave out, going by the ETag when both are sent as servers do. */
    private void answer(Socket socket) throws IOException {
        BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.ISO_8859_1));
        String match = null, since = null;
        for (String line = in.readLine(); line != null && !line.isEmpty(); line = in.readLine()) {
            if (line.startsWith("If-None-Match: ")) match = line.substring(15);
            if (line.startsWith("If-Modified-Since: ")) since = line.substring(19);
        }
        boolean same = match != null ? match.equals(etag) : since != null && since.equals(modified);
        String answer = "HTTP/1.1 " + (same ? "304 Not Modified" : "200 OK") + "\r\nConnection: close\r\n"
            + (etag == null ? "" : "ETag: " + etag + "\r\n") + (modified == null ? "" : "Last-Modified: " + modified + "\r\n")
            + (same ? "\r\n" : "Content-Length: " + body.length() + "\r\n\r\n" + body);
        socket.getOutputStream().write(answer.getBytes(StandardCharsets.ISO_8859_1));
    }

    private List<String> posts(String validator) throws Exception {
        List<String> posts = new ArrayList<>();
        UpdateJob.fetch(address, validator, posts);
        return posts;
    }

    private String validator(String last) throws Exception { return UpdateJob.fetch(address, last, new ArrayList<>()); }

    @Test public void aFeedThatHasNotChangedSinceItsETagGivesNothingNew() throws Exception {
        etag = "W/\"a:1\"";
        assertEquals(Collections.singletonList("https://example.org/a"), posts(null));
        String validator = validator(null);
        assertEquals("If-None-Match:W/\"a:1\"", validator);
        assertEquals(Collections.emptyList(), posts(validator));
        etag = "W/\"a:2\"";
        assertEquals(Collections.singletonList("https://example.org/a"), posts(validator));
        assertEquals("If-None-Match:W/\"a:2\"", validator(validator));
    }

    @Test public void theDateIsUsedOnlyWithoutAnETag() throws Exception {
        modified = "Wed, 23 Dec 2026 08:00:00 GMT";
        String validator = validator(null);
        assertEquals("If-Modified-Since:Wed, 23 Dec 2026 08:00:00 GMT", validator);
        assertEquals(Collections.emptyList(), posts(validator));
        etag = "\"a1\"";
        assertEquals("If-None-Match:\"a1\"", validator(null));
    }

    @Test public void anAnswerWithoutAValidatorClearsTheOldOne() throws Exception {
        assertNull(validator("If-None-Match:\"a1\""));
        // Android refuses to send a value like this one, so keeping it would fail every later check.
        etag = "\"caf\u00e9\"";
        assertNull(validator(null));
    }

    @Test public void aFeedWithoutPostsStillFails() throws Exception {
        etag = "\"a1\"";
        body = "<rss><channel></channel></rss>";
        try { validator(null); } catch (IOException expected) { return; }
        fail("Read a feed without posts");
    }

    /** A feed of two posts, the first of them with this much text. */
    private static String longFeed(int length) {
        char[] text = new char[length];
        Arrays.fill(text, 'x');
        return "<rss><channel><item><link>https://example.org/b</link><description>" + new String(text)
            + "</description></item><item><link>https://example.org/a</link></item></channel></rss>";
    }

    @Test public void aFeedOverTwoMegabytesGivesItsPosts() throws Exception {
        body = longFeed(2 * 1024 * 1024);
        assertEquals(Arrays.asList("https://example.org/b", "https://example.org/a"), posts(null));
    }

    @Test public void aFeedOverEightMegabytesFails() throws Exception {
        body = longFeed(8 * 1024 * 1024);
        try { posts(null); } catch (Exception expected) { return; }
        fail("Read a feed over 8 MB");
    }

    @Test public void aPostThatFailedToQueueKeepsNoValidator() {
        assertEquals("If-None-Match:\"a1\"", Subscriptions.validator("If-None-Match:\"a1\"", Collections.emptyList()));
        assertNull(Subscriptions.validator("If-None-Match:\"a1\"", Collections.singletonList("https://example.org/a")));
    }
}
