package io.github.myapp;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 本地 127.0.0.1 随机端口 HTTP/1.0 流式桥：
 * 响应无 Content-Length，边等 StreamingBuffer 发布新字节边写 socket，全部收完且写完即关连接（EOF）。
 * MediaPlayer 直接把 http://127.0.0.1:&lt;port&gt;/stream.mp3 当数据源。
 */
public final class LocalAudioBridge {

    public interface Listener {
        void onRequest(int connNo, String requestLine, String rangeHeader);
        void onSent(int connNo, long bytesSent);
        void onClosed(int connNo, String reason);
        void onAcceptError(String reason);
    }

    private static final byte[] RESPONSE_HEAD =
        ("HTTP/1.0 200 OK\r\n" +
         "Content-Type: audio/mpeg\r\n" +
         "Connection: close\r\n" +
         "Cache-Control: no-store\r\n\r\n")
            .getBytes(StandardCharsets.US_ASCII);

    private final StreamingBuffer buffer;
    private final Listener listener;
    private final Set<Socket> clients =
        Collections.synchronizedSet(new LinkedHashSet<Socket>());
    private final AtomicInteger connSeq = new AtomicInteger(0);

    private volatile boolean stopped = false;
    private volatile ServerSocket server;
    private volatile Thread acceptThread;

    public LocalAudioBridge(StreamingBuffer buffer, Listener listener) {
        this.buffer = buffer;
        this.listener = listener;
    }

    public synchronized void start() throws IOException {
        if (server != null && !server.isClosed()) {
            throw new IllegalStateException("LocalAudioBridge already started");
        }
        stopped = false;
        server = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"));
        acceptThread = new Thread(new Runnable() {
            @Override public void run() { acceptLoop(); }
        }, "AudioBridge-accept");
        acceptThread.setDaemon(true);
        acceptThread.start();
    }

    public String url() {
        return "http://127.0.0.1:" + port() + "/stream.mp3";
    }

    public int port() {
        ServerSocket s = server;
        return s == null ? -1 : s.getLocalPort();
    }

    private void acceptLoop() {
        while (!stopped) {
            ServerSocket ss = server;
            if (ss == null || ss.isClosed()) break;
            Socket socket;
            try {
                socket = ss.accept();
            } catch (IOException e) {
                if (stopped) break;
                reportAcceptError("accept failed: " + e.getMessage());
                break;
            }
            clients.add(socket);
            final int connNo = connSeq.incrementAndGet();
            final Socket s = socket;
            Thread t = new Thread(new Runnable() {
                @Override public void run() { handleConnection(s, connNo); }
            }, "AudioBridge-conn-" + connNo);
            t.setDaemon(true);
            t.start();
        }
    }

    private void handleConnection(Socket socket, int connNo) {
        String closeReason = "eof";
        long sent = 0;
        try {
            socket.setTcpNoDelay(true);
            String head = readRequestHead(socket.getInputStream());
            String requestLine = "";
            String range = null;
            if (head.length() > 0) {
                String[] lines = head.split("\r\n");
                requestLine = lines.length > 0 ? lines[0] : "";
                for (String line : lines) {
                    String lower = line.toLowerCase(java.util.Locale.US);
                    if (lower.startsWith("range:")) range = line.substring(6).trim();
                }
            }
            listener.onRequest(connNo, requestLine, range);
            OutputStream out = socket.getOutputStream();
            out.write(RESPONSE_HEAD);
            out.flush();
            byte[] buf = new byte[8192];
            while (!stopped) {
                buffer.awaitData(sent, 200);
                int n = buffer.readAt(sent, buf);
                if (n > 0) {
                    out.write(buf, 0, n);
                    out.flush();
                    sent += n;
                    listener.onSent(connNo, sent);
                }
                if (buffer.isFinished() && sent >= buffer.writtenLength()) break;
            }
            if (stopped) closeReason = "stopped";
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            closeReason = "interrupted";
        } catch (IOException e) {
            closeReason = stopped ? "stopped" : ("io error: " + e.getMessage());
            if (!stopped) System.err.println("LocalAudioBridge conn " + connNo + ": " + closeReason);
        } catch (RuntimeException e) {
            closeReason = "error: " + e.getMessage();
            System.err.println("LocalAudioBridge conn " + connNo + ": " + closeReason);
        } finally {
            clients.remove(socket);
            closeQuietly(socket);
            try {
                listener.onClosed(connNo, closeReason);
            } catch (RuntimeException e) {
                System.err.println("LocalAudioBridge onClosed: " + e);
            }
        }
    }

    private static String readRequestHead(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int tail = 0;
        while (buf.size() < 16384) {
            int c = in.read();
            if (c < 0) break;
            buf.write(c);
            tail = (tail << 8) | (c & 0xFF);
            if (tail == 0x0D0A0D0A) break;
        }
        return new String(buf.toByteArray(), StandardCharsets.US_ASCII);
    }

    private void reportAcceptError(String reason) {
        try {
            listener.onAcceptError(reason);
        } catch (RuntimeException e) {
            System.err.println("LocalAudioBridge onAcceptError: " + e);
        }
    }

    public void stop() {
        if (stopped) return;
        stopped = true;
        ServerSocket ss = server;
        if (ss != null) {
            try { ss.close(); } catch (IOException e) {
                System.err.println("LocalAudioBridge close server: " + e.getMessage());
            }
        }
        ArrayList<Socket> snapshot;
        synchronized (clients) { snapshot = new ArrayList<Socket>(clients); }
        for (Socket s : snapshot) closeQuietly(s);
        Thread t = acceptThread;
        if (t != null && t != Thread.currentThread()) t.interrupt();
    }

    private static void closeQuietly(Socket s) {
        try {
            s.close();
        } catch (IOException e) {
            System.err.println("LocalAudioBridge close socket: " + e.getMessage());
        }
    }
}
