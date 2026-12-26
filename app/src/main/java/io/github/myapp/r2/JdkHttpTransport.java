package io.github.myapp.r2;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Map;

public final class JdkHttpTransport implements HttpTransport {

    @Override
    public Response request(String method, String url, Map<String, String> headers, byte[] body) throws Exception {
        HttpURLConnection conn = null;
        boolean reusable = false;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestMethod(method);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(30000);
            applyHeaders(conn, headers);
            writeBody(conn, body);
            int code = conn.getResponseCode();
            String text;
            try (InputStream in = responseStream(conn, code)) {
                text = readAll(in);
            }
            reusable = true;
            return new Response(code, text);
        } finally {
            if (!reusable) closeQuietly(conn);
        }
    }

    private static void closeQuietly(HttpURLConnection conn) {
        if (conn == null) return;
        try {
            conn.disconnect();
        } catch (Exception ignored) {
            // 失败路径清理连接，不影响原始异常
        }
    }

    private static void applyHeaders(HttpURLConnection conn, Map<String, String> headers) {
        if (headers == null) return;
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            conn.setRequestProperty(entry.getKey(), entry.getValue());
        }
    }

    private static void writeBody(HttpURLConnection conn, byte[] body) throws IOException {
        if (body == null || body.length == 0) return;
        conn.setDoOutput(true);
        try (OutputStream out = conn.getOutputStream()) {
            out.write(body);
        }
    }

    private static InputStream responseStream(HttpURLConnection conn, int code) throws IOException {
        InputStream stream = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
        return stream == null ? conn.getInputStream() : stream;
    }

    private static String readAll(InputStream in) throws IOException {
        if (in == null) return "";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
        return out.toString("UTF-8");
    }
}
