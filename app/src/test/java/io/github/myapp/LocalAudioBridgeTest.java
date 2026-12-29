package io.github.myapp;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class LocalAudioBridgeTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private static LocalAudioBridge.Listener noopListener() {
        return new LocalAudioBridge.Listener() {
            public void onRequest(int n, String l, String r) {}
            public void onSent(int n, long b) {}
            public void onClosed(int n, String r) {}
            public void onAcceptError(String r) {}
        };
    }

    @Test public void streamsBytesAsTheyAppendWithHttp10NoLength() throws Exception {
        StreamingBuffer buf = new StreamingBuffer(tmp.newFile("s.mp3"));
        LocalAudioBridge bridge = new LocalAudioBridge(buf, noopListener());
        bridge.start();
        try (Socket s = new Socket("127.0.0.1", bridge.port())) {
            s.setSoTimeout(5000);
            s.getOutputStream().write(("GET /stream.mp3 HTTP/1.1\r\nHost: 127.0.0.1\r\n"
                + "Connection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            s.getOutputStream().flush();
            byte[] part1 = {1, 2, 3, 4};
            buf.append(part1, 0, part1.length);
            BufferedReader in = new BufferedReader(
                new InputStreamReader(s.getInputStream(), StandardCharsets.US_ASCII));
            String status = in.readLine();
            assertEquals("HTTP/1.0 200 OK", status);
            String line;
            boolean hasType = false, hasLen = false;
            while (!(line = in.readLine()).isEmpty()) {
                if (line.startsWith("Content-Type: audio/mpeg")) hasType = true;
                if (line.toLowerCase().startsWith("content-length")) hasLen = true;
            }
            assertTrue(hasType);
            assertFalse(hasLen);
            byte[] got = new byte[4];
            int off = 0;
            while (off < 4) {
                int n = s.getInputStream().read(got, off, 4 - off);
                if (n < 0) break;
                off += n;
            }
            assertArrayEquals(part1, got);
            byte[] part2 = {5, 6};
            buf.append(part2, 0, part2.length);
            buf.finish();
            byte[] rest = new byte[2];
            off = 0;
            while (off < 2) {
                int n = s.getInputStream().read(rest, off, 2 - off);
                if (n < 0) break;
                off += n;
            }
            assertArrayEquals(part2, rest);
            assertEquals(-1, s.getInputStream().read()); // EOF closes after finish
        } finally {
            bridge.stop();
            buf.close();
        }
    }

    @Test public void urlAndPortAre127001AndRangeStillServedFromStart() throws Exception {
        StreamingBuffer buf = new StreamingBuffer(tmp.newFile("r.mp3"));
        LocalAudioBridge bridge = new LocalAudioBridge(buf, noopListener());
        try {
            bridge.start();
            assertEquals("http://127.0.0.1:" + bridge.port() + "/stream.mp3", bridge.url());
            assertTrue(bridge.port() > 0);
            byte[] data = {9, 8, 7};
            buf.append(data, 0, 3);
            buf.finish();
            try (Socket s = new Socket("127.0.0.1", bridge.port())) {
                s.setSoTimeout(5000);
                s.getOutputStream().write(("GET /stream.mp3 HTTP/1.1\r\nHost: 127.0.0.1\r\n"
                    + "Range: bytes=1-\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                s.getOutputStream().flush();
                BufferedReader in = new BufferedReader(
                    new InputStreamReader(s.getInputStream(), StandardCharsets.US_ASCII));
                assertEquals("HTTP/1.0 200 OK", in.readLine());
                String line;
                while (!(line = in.readLine()).isEmpty()) { /* skip headers */ }
                assertEquals(9, s.getInputStream().read());
                assertEquals(8, s.getInputStream().read());
                assertEquals(7, s.getInputStream().read());
                assertEquals(-1, s.getInputStream().read());
            }
        } finally {
            bridge.stop();
            bridge.stop(); // idempotent
            buf.close();
        }
    }
}
