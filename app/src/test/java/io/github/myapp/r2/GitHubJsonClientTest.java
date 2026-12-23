package io.github.myapp.r2;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;

public class GitHubJsonClientTest {

    @Test
    public void loadsRemoteStateAndSavesWithTokenOnlyInHeaders() throws Exception {
        String listJson = "{\n" +
                "  \"version\": 32,\n" +
                "  \"updated_at\": 1797879056,\n" +
                "  \"marquee\": {\"text\":\"t\",\"lead_seconds\":300,\"interval_min\":1,\"interval_max\":1},\n" +
                "  \"carousel\": {\"start_timestamp\": 1797879000,\n" +
                "    \"playlist\": [{\"track\":1,\"file\":\"a/001.mp3\",\"duration\":115}]},\n" +
                "  \"sessions\": []\n" +
                "}";
        FakeTransport fake = new FakeTransport()
                .enqueue(200, "{\"sha\":\"old-sha\",\"content\":\"" + base64(listJson) + "\"}")
                .enqueue(200, "{\"content\":{\"sha\":\"new-sha\"}}");
        GitHubJsonClient client = new GitHubJsonClient(fake, "DTxiaweibing/shrimp-music");

        RemoteConfigState state = client.load("list.json", "main", "secret-token", 1798000000L);
        assertEquals(32, state.getVersion());
        assertEquals(1797879000L, state.getStartTimestamp());
        assertEquals("old-sha", state.getSha());
        assertEquals(1, state.getPlaylist().size());
        assertEquals("a/001.mp3", state.getPlaylist().get(0).getKey());
        assertEquals(115, state.getPlaylist().get(0).getDurationSec());

        String sha = client.save("list.json", "main", "secret-token", "{\"version\":33}", "old-sha");
        assertEquals("new-sha", sha);

        String log = fake.urlAndBodyLog();
        assertFalse(log.contains("secret-token"));
        assertTrue(fake.sawAuthHeader("Bearer secret-token"));
        assertTrue(log.contains("/repos/DTxiaweibing/shrimp-music/contents/list.json?ref=main"));
        assertTrue(log.contains("\"sha\":\"old-sha\""));
    }

    @Test
    public void save_conflictAbortsWithoutRetryOrLoad() throws Exception {
        FakeTransport fake = new FakeTransport().enqueue(409, "{\"message\":\"conflict\"}");
        GitHubJsonClient client = new GitHubJsonClient(fake, "DTxiaweibing/shrimp-music");

        GitHubConflictException thrown = assertThrows(GitHubConflictException.class,
                () -> client.save("list.json", "main", "secret-token", "{\"version\":6}", "old-sha"));

        assertEquals("远端 list.json 已被其他设备修改，请重新上传", thrown.getMessage());
        assertEquals(1, fake.calls.size());
        assertEquals("PUT", fake.calls.get(0).method);
        assertTrue(fake.calls.get(0).body.contains("\"sha\":\"old-sha\""));
        assertFalse(fake.calls.get(0).body.contains("new-sha"));
    }

    @Test
    public void save_otherFailureStillThrowsIllegalState() throws Exception {
        FakeTransport fake = new FakeTransport().enqueue(500, "{\"message\":\"boom\"}");
        GitHubJsonClient client = new GitHubJsonClient(fake, "DTxiaweibing/shrimp-music");

        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> client.save("list.json", "main", "secret-token", "{\"version\":6}", "old-sha"));

        assertEquals("GitHub save failed: HTTP 500", thrown.getMessage());
        assertEquals(1, fake.calls.size());
    }

    @Test
    public void missingFileReturnsDefaultState() throws Exception {
        FakeTransport fake = new FakeTransport().enqueue(404, "{\"message\":\"Not Found\"}");
        GitHubJsonClient client = new GitHubJsonClient(fake, "DTxiaweibing/shrimp-music");

        RemoteConfigState state = client.load("list.json", "main", "secret-token", 1798000000L);

        assertEquals(0, state.getVersion());
        assertEquals(1798000000L, state.getStartTimestamp());
        assertNull(state.getSha());
        assertTrue(state.getPlaylist().isEmpty());
    }

    private static String base64(String text) {
        return Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    private static final class FakeTransport implements HttpTransport {
        private final Queue<Response> responses = new ArrayDeque<>();
        private final List<Call> calls = new ArrayList<>();

        FakeTransport enqueue(int code, String body) {
            responses.add(new Response(code, body));
            return this;
        }

        @Override
        public Response request(String method, String url, Map<String, String> headers, byte[] body) {
            String bodyText = body == null ? "" : new String(body, StandardCharsets.UTF_8);
            calls.add(new Call(method, url, headers == null ? new HashMap<String, String>() : new HashMap<>(headers), bodyText));
            Response next = responses.poll();
            return next == null ? new Response(500, "{}") : next;
        }

        String urlAndBodyLog() {
            StringBuilder sb = new StringBuilder();
            for (Call call : calls) {
                sb.append(call.method).append(' ').append(call.url).append('\n').append(call.body).append('\n');
            }
            return sb.toString();
        }

        boolean sawAuthHeader(String value) {
            for (Call call : calls) {
                if (value.equals(call.headers.get("Authorization"))) return true;
            }
            return false;
        }
    }

    private static final class Call {
        final String method;
        final String url;
        final Map<String, String> headers;
        final String body;

        Call(String method, String url, Map<String, String> headers, String body) {
            this.method = method;
            this.url = url;
            this.headers = headers;
            this.body = body;
        }
    }
}
