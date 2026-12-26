package io.github.myapp.r2;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;

public final class R2RangeReader {

    private static final int BUFFER_SIZE = 8192;
    private final R2Credentials credentials;

    public R2RangeReader(R2Credentials credentials) {
        this.credentials = credentials;
    }

    public byte[] read(String bucket, String key, long start, long endInclusive) {
        HttpURLConnection conn = null;
        boolean reusable = false;
        try {
            conn = openSignedGet(bucket, key);
            conn.setRequestProperty("Range", "bytes=" + start + "-" + endInclusive);
            int code = conn.getResponseCode();
            if (code != 200 && code != 206) {
                throw new R2Exception("Range 读取失败，HTTP " + code);
            }
            int max = (int) Math.max(0, endInclusive - start + 1);
            byte[] data = readBounded(conn.getInputStream(), max);
            reusable = true;
            return data;
        } catch (IOException e) {
            throw new R2Exception("Range 读取失败: " + key, e);
        } finally {
            if (!reusable) closeQuietly(conn);
        }
    }

    public byte[] readSuffix(String bucket, String key, long maxBytes, long fileSize) {
        long start = Math.max(0L, fileSize - maxBytes);
        return read(bucket, key, start, fileSize - 1);
    }

    private HttpURLConnection openSignedGet(String bucket, String key) throws IOException {
        String path = "/" + encodeSegment(bucket) + "/" + encodeKey(key);
        String host = credentials.getEndpoint();
        String amzDate = S3Signer.currentAmzDate(new java.util.Date());
        S3Signer signer = new S3Signer(credentials.getAccessKey(), credentials.getSecretKey());
        String auth = signer.sign("GET", host, path, "", S3Signer.emptyPayloadHash(), amzDate);
        URL url = new URL("https://" + host + path);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(30000);
        conn.setRequestProperty("x-amz-date", amzDate);
        conn.setRequestProperty("x-amz-content-sha256", S3Signer.emptyPayloadHash());
        conn.setRequestProperty("Authorization", auth);
        return conn;
    }

    private static byte[] readBounded(InputStream in, int maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[BUFFER_SIZE];
        int remaining = maxBytes;
        try (InputStream input = in) {
            int n;
            while (remaining > 0
                    && (n = input.read(buffer, 0, Math.min(buffer.length, remaining))) != -1) {
                out.write(buffer, 0, n);
                remaining -= n;
            }
        }
        return out.toByteArray();
    }

    private static String encodeKey(String key) {
        if (key == null || key.isEmpty()) return "";
        String[] parts = key.split("/", -1);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) sb.append('/');
            sb.append(encodeSegment(parts[i]));
        }
        return sb.toString();
    }

    private static String encodeSegment(String value) {
        try {
            return URLEncoder.encode(value == null ? "" : value, "UTF-8")
                    .replace("+", "%20").replace("%2F", "/");
        } catch (Exception e) {
            return value == null ? "" : value;
        }
    }

    private static void closeQuietly(HttpURLConnection conn) {
        if (conn != null) {
            try { conn.disconnect(); } catch (Exception ignored) { }
        }
    }
}
