package com.example.itdesk;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ChatHttpTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final HttpServer DEEPSEEK = startDeepSeek();
    private static final HttpClient CLIENT =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @LocalServerPort
    private int port;

    @DynamicPropertySource
    static void configureUpstream(DynamicPropertyRegistry registry) {
        registry.add("spring.ai.deepseek.api-key", () -> "local-test-key");
        registry.add("spring.ai.deepseek.chat.base-url",
                () -> "http://127.0.0.1:" + DEEPSEEK.getAddress().getPort());
    }

    @AfterAll
    static void stopUpstream() {
        DEEPSEEK.stop(0);
        CLIENT.close();
    }

    @Test
    void syncReturnsTheCompleteAnswer() throws Exception {
        var response = post("/api/chat", "application/json", """
                {"message":"VPN 怎么排查？"}
                """);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(response.body()).path("answer").asString(""))
                .isEqualTo("先检查网络，再确认 VPN 客户端。");
    }

    @Test
    void streamEmitsSeparateDeltasWithWhitespaceAndFinishes() throws Exception {
        var response = post("/api/chat/stream", "text/event-stream", """
                {"message":"VPN 怎么排查？"}
                """);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type").orElse(""))
                .startsWith("text/event-stream");
        assertThat(sseLines(response)).containsExactly(
                "event:delta", "data:{\"text\":\"你好\"}",
                "event:delta", "data:{\"text\":\" IT\\n服务台\"}",
                "event:done", "data:{\"text\":\"\"}");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/chat", "/api/chat/stream"})
    void blankMessageIsRejectedBeforeCallingTheModel(String path) throws Exception {
        var response = post(path, "*/*", """
                {"message":"   "}
                """);

        assertThat(response.statusCode()).isEqualTo(400);
    }

    @Test
    void syncUpstreamFailureReturnsBadGateway() throws Exception {
        var response = post("/api/chat", "application/json", """
                {"message":"模拟上游失败"}
                """);

        assertThat(response.statusCode()).isEqualTo(502);
    }

    @Test
    void streamingUpstreamFailureEmitsErrorWithoutDone() throws Exception {
        var response = post("/api/chat/stream", "text/event-stream", """
                {"message":"模拟上游失败"}
                """);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(sseLines(response)).containsExactly(
                "event:chat-error", "data:{\"text\":\"模型调用失败，请稍后重试。\"}");
    }

    private HttpResponse<String> post(String path, String accept, String body)
            throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(15))
                .header("Content-Type", "application/json")
                .header("Accept", accept)
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        return CLIENT.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private static List<String> sseLines(HttpResponse<String> response) {
        return response.body().lines()
                .filter(line -> !line.isBlank())
                .map(line -> line.replaceFirst("^(event|data): ", "$1:"))
                .toList();
    }

    private static HttpServer startDeepSeek() {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/chat/completions", ChatHttpTest::complete);
            server.start();
            return server;
        }
        catch (IOException exception) {
            throw new IllegalStateException("Cannot start local DeepSeek test server", exception);
        }
    }

    private static void complete(HttpExchange exchange) throws IOException {
        try (exchange) {
            var request = JSON.readTree(exchange.getRequestBody().readAllBytes());
            var message = request.path("messages").path(0).path("content").asString("");

            if (!"POST".equals(exchange.getRequestMethod())
                    || !"/chat/completions".equals(exchange.getRequestURI().getPath())
                    || !"Bearer local-test-key".equals(exchange.getRequestHeaders().getFirst("Authorization"))
                    || !"deepseek-flash".equals(request.path("model").asString(""))
                    || !"disabled".equals(request.path("thinking").path("type").asString(""))
                    || message.isBlank()) {
                sendJson(exchange, 400, """
                        {"error":{"message":"Unexpected request to the local test server"}}
                        """);
                return;
            }

            if ("模拟上游失败".equals(message)) {
                sendJson(exchange, 401, """
                        {"error":{"message":"Local test upstream rejected the request"}}
                        """);
                return;
            }

            if (request.path("stream").asBoolean()) {
                exchange.getResponseHeaders().set("Content-Type", "text/event-stream; charset=utf-8");
                exchange.sendResponseHeaders(200, 0);
                sendChunk(exchange, """
                        {"id":"stream-1","object":"chat.completion.chunk","created":1,"model":"deepseek-flash","choices":[{"index":0,"delta":{"role":"assistant","content":"你好"},"finish_reason":null}]}
                        """);
                sendChunk(exchange, """
                        {"id":"stream-1","object":"chat.completion.chunk","created":1,"model":"deepseek-flash","choices":[{"index":0,"delta":{"content":" IT\\n服务台"},"finish_reason":null}]}
                        """);
                sendChunk(exchange, """
                        {"id":"stream-1","object":"chat.completion.chunk","created":1,"model":"deepseek-flash","choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}
                        """);
                sendChunk(exchange, "[DONE]");
                return;
            }

            sendJson(exchange, 200, """
                    {"id":"sync-1","object":"chat.completion","created":1,"model":"deepseek-flash",
                     "choices":[{"index":0,"message":{"role":"assistant","content":"先检查网络，再确认 VPN 客户端。"},"finish_reason":"stop"}],
                     "usage":{"prompt_tokens":8,"completion_tokens":12,"total_tokens":20}}
                    """);
        }
    }

    private static void sendJson(HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    private static void sendChunk(HttpExchange exchange, String chunk) throws IOException {
        exchange.getResponseBody().write(("data: " + chunk.strip() + "\n\n")
                .getBytes(StandardCharsets.UTF_8));
        exchange.getResponseBody().flush();
    }
}
