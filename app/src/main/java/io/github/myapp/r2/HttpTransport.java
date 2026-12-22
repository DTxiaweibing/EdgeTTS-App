package io.github.myapp.r2;

import java.util.Map;

public interface HttpTransport {

    final class Response {
        private final int code;
        private final String body;

        public Response(int code, String body) {
            this.code = code;
            this.body = body == null ? "" : body;
        }

        public int getCode() {
            return code;
        }

        public String getBody() {
            return body;
        }
    }

    Response request(String method, String url, Map<String, String> headers, byte[] body) throws Exception;
}
