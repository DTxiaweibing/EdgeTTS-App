package io.github.myapp;

import org.java_websocket.client.WebSocketClient;
import org.java_websocket.drafts.Draft_6455;
import org.java_websocket.handshake.ServerHandshake;

import java.net.URI;
import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.whitemagic2014.tts.EdgeGec;
import io.github.whitemagic2014.tts.EdgeTtsClock;

/**
 * 单段 Edge WebSocket 流式客户端：阻塞 start() 收完一段（turn.end）或取消后返回。
 * 实例级取消位（不动 DirectEdgeTTS 的静态 cancel），与批量合成互不干扰。
 * 纯 Java（无 android.*），可 JVM 单测（fixedUrl 构造直接连本地测试服务器）。
 */
public final class EdgeStreamClient implements SegmentStream {

    public interface Listener {
        void onAudio(byte[] audio, int length);
        void onWordBoundary(long startMs, long endMs, String word);
    }

    public static final SegmentStreamFactory DEFAULT_FACTORY = new SegmentStreamFactory() {
        @Override public SegmentStream create(String locale, String voiceName, String content,
                                              int ratePercent, int connectTimeoutMs,
                                              Listener listener) {
            return new EdgeStreamClient(locale, voiceName, content, ratePercent,
                connectTimeoutMs, listener);
        }
    };

    private static final long IDLE_TIMEOUT_MS = 60000L;

    private final String fixedUrl;
    private final String locale;
    private final String voiceName;
    private final String content;
    private final int ratePercent;
    private final int connectTimeoutMs;
    private final Listener listener;

    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private final AtomicBoolean receivedAudio = new AtomicBoolean(false);
    private final AtomicBoolean turnEnded = new AtomicBoolean(false);
    private final List<String> errors = Collections.synchronizedList(new ArrayList<String>());
    private volatile WebSocketClient current;
    private volatile CountDownLatch done = new CountDownLatch(1);
    private volatile boolean opened = false;
    private volatile Exception connectError;
    private volatile long lastActivityMs = 0L;

    public EdgeStreamClient(String locale, String voiceName, String content, int ratePercent,
                            int connectTimeoutMs, Listener listener) {
        this(null, locale, voiceName, content, ratePercent, connectTimeoutMs, listener);
    }

    public EdgeStreamClient(String fixedUrl, String locale, String voiceName, String content,
                            int ratePercent, int connectTimeoutMs, Listener listener) {
        this.fixedUrl = fixedUrl;
        this.locale = locale;
        this.voiceName = voiceName;
        this.content = content;
        this.ratePercent = ratePercent;
        this.connectTimeoutMs = connectTimeoutMs;
        this.listener = listener;
    }

    @Override public void start() throws Exception {
        Exception last = null;
        String detail = "未知错误";
        for (int attempt = 1; attempt <= 3; attempt++) {
            if (cancelled.get()) return;
            try {
                attemptOnce();
                return;
            } catch (Exception e) {
                if (cancelled.get()) return;
                last = e;
                detail = e.getMessage();
                if (receivedAudio.get()) {
                    throw new RuntimeException("流式接收失败：" + detail, e);
                }
                if (attempt < 3) {
                    if (fixedUrl == null) EdgeTtsClock.resetSync();
                    try {
                        Thread.sleep(800);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
            }
        }
        throw new RuntimeException("连接 Edge 语音失败（已重试 3 次）：" + detail, last);
    }

    private void resetAttemptState() {
        receivedAudio.set(false);
        turnEnded.set(false);
        opened = false;
        connectError = null;
        errors.clear();
        done = new CountDownLatch(1);
        lastActivityMs = System.currentTimeMillis();
    }

    private void attemptOnce() throws Exception {
        resetAttemptState();
        WebSocketClient client = new SessionSocket(new URI(resolveUrl()));
        current = client;
        try {
            if (cancelled.get()) return;
            try {
                client.connectBlocking();
            } catch (Throwable t) {
                connectError = (t instanceof Exception) ? (Exception) t : new Exception(t);
            }
            if (cancelled.get()) return;
            if (!client.isOpen()) {
                throw new RuntimeException("websocket 连接失败, readyState="
                    + client.getReadyState() + "，原因：" + whyNotOpen(), connectError);
            }
            sendRequests(client);
            waitForDone();
        } finally {
            closeClient(client);
        }
        if (cancelled.get()) return;
        if (!errors.isEmpty()) throw new RuntimeException("Edge TTS 错误: " + errors.get(0));
        if (!turnEnded.get()) throw new RuntimeException("连接提前关闭（未收到 turn.end）");
    }

    private void closeClient(WebSocketClient client) {
        try { client.close(); } catch (Exception e) {
            System.err.println("EdgeStreamClient close: " + e.getMessage());
        }
        if (current == client) current = null;
    }

    /** 每个连接尝试一个独立 Socket：协议回调逻辑拆到外部方法，避免匿名类拖长函数。 */
    private final class SessionSocket extends WebSocketClient {
        SessionSocket(URI uri) {
            super(uri, new Draft_6455(), buildHeaders(), connectTimeoutMs);
        }
        @Override public void onOpen(ServerHandshake handshakedata) {
            opened = true;
            lastActivityMs = System.currentTimeMillis();
        }
        @Override public void onMessage(String message) { handleText(message); }
        @Override public void onMessage(ByteBuffer bytes) { handleBinary(bytes); }
        @Override public void onClose(int code, String reason, boolean remote) { handleClose(code); }
        @Override public void onError(Exception ex) { handleError(ex); }
    }

    private static Map<String, String> buildHeaders() {
        Map<String, String> headers = new HashMap<String, String>();
        headers.put("Origin", "chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold");
        headers.put("User-Agent", "Mozilla/5.0 Chrome/143.0.0.0 Edg/143.0.0.0");
        headers.put("Accept-Encoding", "gzip, deflate, br, zstd");
        headers.put("Accept-Language", "en-US,en;q=0.9");
        return headers;
    }

    private void handleText(String message) {
        lastActivityMs = System.currentTimeMillis();
        if (cancelled.get()) { done.countDown(); return; }
        if (EdgeTtsProtocol.isTurnEnd(message)) {
            turnEnded.set(true);
            done.countDown();
            return;
        }
        if (message == null || !message.contains("Path:audio.metadata")) return;
        List<String> words = new ArrayList<String>();
        List<long[]> bounds = EdgeTtsProtocol.parseWordBoundaries(message, words);
        for (int i = 0; i < bounds.size(); i++) {
            if (cancelled.get()) break;
            try {
                listener.onWordBoundary(bounds.get(i)[0], bounds.get(i)[1], words.get(i));
            } catch (RuntimeException e) {
                errors.add("listener: " + e.getMessage());
                done.countDown();
                break;
            }
        }
    }

    private void handleBinary(ByteBuffer bytes) {
        lastActivityMs = System.currentTimeMillis();
        if (cancelled.get()) return;
        ByteBuffer dup = bytes.duplicate();
        byte[] raw = new byte[dup.remaining()];
        dup.get(raw);
        int skip = EdgeTtsProtocol.audioFrameStart(raw);
        int len = raw.length - skip;
        if (len <= 0) return;
        byte[] audio = skip == 0 ? raw : Arrays.copyOfRange(raw, skip, raw.length);
        receivedAudio.set(true);
        try {
            listener.onAudio(audio, audio.length);
        } catch (RuntimeException e) {
            errors.add("listener: " + e.getMessage());
            done.countDown();
        }
    }

    private void handleClose(int code) {
        if (code == 1007) errors.add("语音不存在或无法合成 (code 1007)");
        done.countDown();
    }

    private void handleError(Exception ex) {
        connectError = ex;
        errors.add(describe(ex));
        done.countDown();
    }

    private String resolveUrl() {
        if (fixedUrl != null) return fixedUrl;
        try {
            long ticks = EdgeTtsClock.getAdjustedTicks();
            String token = EdgeGec.generateToken(ticks);
            return EdgeTtsProtocol.buildUrl(EdgeTtsProtocol.TRUSTED_CLIENT_TOKEN, token);
        } catch (Throwable t) {
            return EdgeTtsProtocol.EDGE_URL_BASE + "?TrustedClientToken="
                + EdgeTtsProtocol.TRUSTED_CLIENT_TOKEN;
        }
    }

    private String whyNotOpen() {
        synchronized (errors) {
            if (!errors.isEmpty()) return errors.get(errors.size() - 1);
        }
        if (connectError != null) return describe(connectError);
        return "握手被拒绝/无响应";
    }

    private void sendRequests(WebSocketClient client) throws Exception {
        String dateStr = new SimpleDateFormat(
            "EEE MMM dd yyyy HH:mm:ss 'GMT'Z (zzzz)", Locale.ENGLISH).format(new Date());
        String reqId = UUID.randomUUID().toString().replace("-", "");
        String config = EdgeTtsProtocol.buildSpeechConfig(dateStr);
        String ssml = EdgeTtsProtocol.buildSsml(locale, voiceName, content, ratePercent);
        String ssmlMessage = EdgeTtsProtocol.buildSsmlMessage(reqId, dateStr, ssml);
        client.send(config);
        client.send(ssmlMessage);
    }

    private void waitForDone() throws InterruptedException {
        CountDownLatch latch = done;
        while (!cancelled.get() && !latch.await(1, TimeUnit.SECONDS)) {
            if (System.currentTimeMillis() - lastActivityMs > IDLE_TIMEOUT_MS) {
                errors.add("接收超时");
                break;
            }
        }
    }

    private static String describe(Throwable t) {
        if (t == null) return "未知错误";
        String msg = t.getClass().getSimpleName() + ": " + t.getMessage();
        String lower = msg.toLowerCase(Locale.US);
        if (lower.contains("403")) {
            msg += "（服务器拒绝连接：多为手机系统时间不准，或网络被拦截）";
        } else if (t instanceof java.net.UnknownHostException) {
            msg += "（域名解析失败，请检查网络）";
        } else if (lower.contains("timeout") || lower.contains("timed out")) {
            msg += "（连接超时，请检查网络）";
        } else if (lower.contains("ssl") || lower.contains("certificate")) {
            msg += "（TLS 握手失败，请检查系统时间和网络）";
        }
        return msg;
    }

    @Override public void cancel() {
        cancelled.set(true);
        CountDownLatch latch = done;
        if (latch != null) latch.countDown();
        WebSocketClient c = current;
        if (c != null) {
            try {
                c.close();
            } catch (Exception e) {
                System.err.println("EdgeStreamClient cancel close: " + e.getMessage());
            }
        }
    }
}
