package dev.xave.reader;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import org.junit.Test;

public final class LocalImportTest {
    /** Whether a PDF link whose server answers with status fails for good, rather than for now. */
    private static boolean failsForGood(int status) throws Exception {
        try (ServerSocket server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))) {
            new Thread(() -> {
                while (!server.isClosed()) try (Socket socket = server.accept()) {
                    BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.ISO_8859_1));
                    for (String line = in.readLine(); line != null && !line.isEmpty();) line = in.readLine();
                    socket.getOutputStream().write(("HTTP/1.1 " + status + " Error\r\nConnection: close\r\nContent-Length: 0\r\n\r\n")
                        .getBytes(StandardCharsets.ISO_8859_1));
                } catch (IOException closed) { }
            }).start();
            String url = "http://127.0.0.1:" + server.getLocalPort() + "/paper.pdf";
            return assertThrows(IOException.class, () -> LocalImport.remotePdf(null, url)) instanceof LocalImport.Unsavable;
        }
    }

    @Test public void aMissingOrRefusedPdfFailsForGood() throws Exception {
        assertEquals(true, failsForGood(403));
        assertEquals(true, failsForGood(404));
        assertEquals(true, failsForGood(410));
    }

    @Test public void aBusyServerFailsForNow() throws Exception {
        assertEquals(false, failsForGood(408));
        assertEquals(false, failsForGood(429));
        assertEquals(false, failsForGood(500));
        assertEquals(false, failsForGood(503));
    }
}
