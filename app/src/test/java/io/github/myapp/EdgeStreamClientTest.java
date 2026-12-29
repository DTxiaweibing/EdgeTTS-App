package io.github.myapp;

import java.io.ByteArrayOutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.java_websocket.WebSocket;
import org.java_websocket.handshake.ClientHandshake;
import org.java_websocket.server.WebSocketServer;
import org.junit.Test;
import static org.junit.Assert.*;

public class EdgeStreamClientTest {

    private static byte[] audioFrame(byte... payload) {
        byte[] head = "X-RequestId:1\r\nPath:audio\r\n".getBytes(StandardCharsets.US_ASCII);
        byte[] out = new byte[head.length + payload.length];
        System.arraycopy(head, 0, out, 0, head.length);
        System.arraycopy(payload, 0, out, head.length, payload.length);
        return out;
    }

    @Test public void receivesAudioAndWordBoundaryFromLocalServer() throws Exception {
        final CountDownLatch started = new CountDownLatch(1);
        WebSocketServer server = new WebSocketServer(new InetSocketAddress("127.0.0.1", 0)) {
            @Override public void onStart() { started.countDown(); }
            @Override public void onOpen(WebSocket conn, ClientHandshake handshake) {
                try {
                    String meta = "X-RequestId:1\r\nPath:audio.metadata\r\n\r\n{\"Metadata\":[{"
                        + "\"Type\":\"WordBoundary\",\"Data\":{\"Offset\":1000000,"
                        + "\"Duration\":5000000,\"text\":{\"Text\":\"清晨\"}}}]}";
                    conn.send(meta);
                    conn.send(audioFrame((byte) 0xFF, (byte) 0xF3, (byte) 1, (byte) 2));
                    conn.send(audioFrame((byte) 0xFF, (byte) 0xF3, (byte) 3));
                    conn.send("X-RequestId:1\r\nPath:turn.end\r\n\r\n");
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
            @Override public void onClose(WebSocket conn, int code, String reason, boolean remote) {}
            @Override public void onMessage(WebSocket conn, String message) {}
            @Override public void onMessage(WebSocket conn, ByteBuffer message) {}
            @Override public void onError(WebSocket conn, Exception ex) { ex.printStackTrace(); }
        };
        server.start();
        assertTrue(started.await(5, TimeUnit.SECONDS));
        try {
            final ByteArrayOutputStream audio = new ByteArrayOutputStream();
            final List<long[]> words = new ArrayList<long[]>();
            final List<String> texts = new ArrayList<String>();
            EdgeStreamClient c = new EdgeStreamClient("ws://127.0.0.1:" + server.getPort(),
                "zh-CN", "zh-CN-XiaoxiaoNeural", "清晨", 0, 2000,
                new EdgeStreamClient.Listener() {
                    @Override public void onAudio(byte[] a, int len) { audio.write(a, 0, len); }
                    @Override public void onWordBoundary(long s, long e, String w) {
                        words.add(new long[]{s, e});
                        texts.add(w);
                    }
                });
            c.start();
            assertArrayEquals(new byte[]{(byte) 0xFF, (byte) 0xF3, 1, 2, (byte) 0xFF, (byte) 0xF3, 3},
                audio.toByteArray());
            assertEquals(1, words.size());
            assertEquals("清晨", texts.get(0));
            assertEquals(100L, words.get(0)[0]);
            assertEquals(600L, words.get(0)[1]);
        } finally {
            server.stop(1000);
        }
    }

    @Test public void serverClosingImmediatelyMakesStartThrow() throws Exception {
        final CountDownLatch started = new CountDownLatch(1);
        final AtomicInteger connections = new AtomicInteger(0);
        WebSocketServer server = new WebSocketServer(new InetSocketAddress("127.0.0.1", 0)) {
            @Override public void onStart() { started.countDown(); }
            @Override public void onOpen(WebSocket conn, ClientHandshake handshake) {
                connections.incrementAndGet();
                conn.close(1000, "bye");
            }
            @Override public void onClose(WebSocket conn, int code, String reason, boolean remote) {}
            @Override public void onMessage(WebSocket conn, String message) {}
            @Override public void onMessage(WebSocket conn, ByteBuffer message) {}
            @Override public void onError(WebSocket conn, Exception ex) {}
        };
        server.start();
        assertTrue(started.await(5, TimeUnit.SECONDS));
        try {
            EdgeStreamClient c = new EdgeStreamClient("ws://127.0.0.1:" + server.getPort(),
                "zh-CN", "zh-CN-XiaoxiaoNeural", "清晨", 0, 2000,
                new EdgeStreamClient.Listener() {
                    @Override public void onAudio(byte[] a, int len) {}
                    @Override public void onWordBoundary(long s, long e, String w) {}
                });
            boolean thrown = false;
            try {
                c.start();
            } catch (RuntimeException expected) {
                thrown = true;
                assertNotNull(expected.getMessage());
            }
            assertTrue(thrown);
            assertTrue(connections.get() >= 1);
        } finally {
            server.stop(1000);
        }
    }

    @Test public void unavailablePortThrowsNonCancellationError() throws Exception {
        int port;
        try (ServerSocket ss = new ServerSocket(0, 1,
            java.net.InetAddress.getByName("127.0.0.1"))) {
            port = ss.getLocalPort();
        }
        EdgeStreamClient c = new EdgeStreamClient("ws://127.0.0.1:" + port,
            "zh-CN", "zh-CN-XiaoxiaoNeural", "清晨", 0, 400,
            new EdgeStreamClient.Listener() {
                @Override public void onAudio(byte[] a, int len) {}
                @Override public void onWordBoundary(long s, long e, String w) {}
            });
        boolean thrown = false;
        try {
            c.start();
        } catch (RuntimeException expected) {
            thrown = true;
            assertNotNull(expected.getMessage());
            assertFalse(expected.getMessage().contains("取消"));
        }
        assertTrue(thrown);
    }

    @Test public void cancelBeforeStartReturnsWithoutConnecting() throws Exception {
        EdgeStreamClient c = new EdgeStreamClient("ws://127.0.0.1:1",
            "zh-CN", "zh-CN-XiaoxiaoNeural", "清晨", 0, 200,
            new EdgeStreamClient.Listener() {
                @Override public void onAudio(byte[] a, int len) {}
                @Override public void onWordBoundary(long s, long e, String w) {}
            });
        c.cancel();
        c.start(); // 直接返回，不抛异常
    }
}
