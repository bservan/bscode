package dev.bscode.requests;

import java.util.List;

/** Everything the page's form holds: what is sent, and what history brings back. */
public record RequestSpec(Protocol protocol, String method, String url, List<Header> headers, String body,
        HttpVersion httpVersion, int timeoutSeconds, boolean followRedirects, LineEnding lineEnding) {

    public enum HttpVersion { AUTO, HTTP_1_1, HTTP_2 }

    /** What a socket session puts after each message it sends. */
    public enum LineEnding {
        NONE(""), LF("\n"), CRLF("\r\n");

        private final String text;

        LineEnding(String text) {
            this.text = text;
        }

        /** The text as it goes on the wire: line breaks made this ending, and one at the end. */
        public String apply(String message) {
            if (this == NONE) return message;
            String normal = message.replace("\r\n", "\n");
            return (this == CRLF ? normal.replace("\n", "\r\n") : normal) + text;
        }
    }

    public RequestSpec {
        method = method == null || method.isBlank() ? "GET" : method.strip();
        url = url == null ? "" : url.strip();
        headers = List.copyOf(headers == null ? List.of() : headers);
        body = body == null ? "" : body;
        httpVersion = httpVersion == null ? HttpVersion.AUTO : httpVersion;
        timeoutSeconds = Math.max(1, timeoutSeconds);
        lineEnding = lineEnding == null ? LineEnding.LF : lineEnding;
    }

    /** One line for the history list. */
    public String summary() {
        return (protocol.usesHttp() ? method + " " : protocol.label() + " ") + url;
    }
}
