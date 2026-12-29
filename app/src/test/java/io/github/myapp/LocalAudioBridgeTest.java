package io.github.myapp;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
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

    /** 逐字节读响应头一行（不能套 BufferedReader：它会预读并吞掉紧随其后的音频体）。 */
    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') break;
            if (c != '\r') buf.write(c);
        }
        return new String(buf.toByteArray(), StandardCharsets.US_ASCII);
    }

    private static byte[] readFully(InputStream in, int n) throws IOException {
        byte[] out = new byte[n];
        int off = 0;
        while (off < n) {
            int r = in.read(out, off, n - off);
            if (r < 0) break;
            off += r;
        }
        return out;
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
            InputStream in = s.getInputStream();
            String status = readLine(in);
            assertEquals("HTTP/1.0 200 OK", status);
            String line;
            boolean hasType = false, hasLen = false;
            while (!(line = readLine(in)).isEmpty()) {
                if (line.startsWith("Content-Type: audio/mpeg")) hasType = true;
                if (line.toLowerCase().startsWith("content-length")) hasLen = true;
            }
            assertTrue(hasType);
            assertFalse(hasLen);
            byte[] part1 = {1, 2, 3, 4};
            buf.append(part1, 0, part1.length);
            assertArrayEquals(part1, readFully(in, 4));
            byte[] part2 = {5, 6};
            buf.append(part2, 0, part2.length);
            buf.finish();
            assertArrayEquals(part2, readFully(in, 2));
            assertEquals(-1, in.read()); // EOF closes after finish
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
                InputStream in = s.getInputStream();
                assertEquals("HTTP/1.0 200 OK", readLine(in));
                String line;
                while (!(line = readLine(in)).isEmpty()) { /* skip headers */ }
                assertArrayEquals(data, readFully(in, 3));
                assertEquals(-1, in.read());
            }
        } finally {
            bridge.stop();
            bridge.stop(); // idempotent
            buf.close();
        }
    }
}
