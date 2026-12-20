package com.czit.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

class SpringAiDeepSeekClientTest {
    private final ObjectMapper json = new ObjectMapper();
    private final AtomicReference<JsonNode> request = new AtomicReference<>();
    private final AtomicReference<Throwable> serverFailure = new AtomicReference<>();
    private HttpServer server;
    private AiProperties properties;

    @BeforeEach void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        server.start();
        properties = new AiProperties();
        properties.setApiKey("local-fixture");
        properties.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
        properties.setModel("mock-deepseek");
        properties.setTimeoutSeconds(5);
    }

    @AfterEach void stop() {
        server.stop(0);
        assertNull(serverFailure.get(), () -> "Local fake upstream failed: " + serverFailure.get());
    }

    @Test void streamsTextAndUsesSpringAiToAssembleSplitToolArgs() {
        respond(200, "text/event-stream", exchange -> {
            var output = new StringBuilder();
            output.append(frame(Map.of("role", "assistant", "content", "这是"), null));
            output.append(frame(Map.of("content", "穿搭建议"), null));
            output.append(frame(Map.of("tool_calls", List.of(Map.of(
                    "index", 0, "id", "call_01", "type", "function",
                    "function", Map.of("name", "search_wardrobe", "arguments", "{\"lim")))), null));
            output.append(frame(Map.of("tool_calls", List.of(Map.of(
                    "index", 0, "function", Map.of("arguments", "it\":12}")))), null));
            output.append(frame(Map.of(), "tool_calls")).append("data: [DONE]\n\n");
            write(exchange, output.toString());
        });
        var sink = new Capture();
        new SpringAiDeepSeekClient(properties).stream(
                List.of(Map.of("role", "system", "content", "Recommend outfits"), Map.of("role", "user", "content", "通勤")),
                List.of(Map.of("type", "function", "function", Map.of("name", "search_wardrobe", "description", "Read wardrobe",
                        "parameters", Map.of("type", "object", "properties", Map.of("limit", Map.of("type", "integer")))))),
                sink);
        assertEquals("这是穿搭建议", String.join("", sink.text));
        assertEquals(List.of(new LlmClient.LlmToolCall("call_01", "search_wardrobe", "{\"limit\":12}")), sink.calls);
        assertTrue(request.get().path("stream").asBoolean());
        assertEquals("mock-deepseek", request.get().path("model").asText());
        assertEquals("search_wardrobe", request.get().path("tools").get(0).path("function").path("name").asText());
    }

    @Test void sendsToolResponsesInNextRound() {
        respond(200, "text/event-stream", ex -> write(ex,
                frame(Map.of("role", "assistant", "content", "已核对"), null) +
                frame(Map.of(), "stop") + "data: [DONE]\n\n"));
        var sink = new Capture();
        new SpringAiDeepSeekClient(properties).stream(List.of(
                Map.of("role", "user", "content", "选衣物"),
                Map.of("role", "assistant", "content", "", "tool_calls", List.of(
                        Map.of("id", "call_01", "function", Map.of("name", "search_wardrobe", "arguments", "{}")),
                        Map.of("id", "call_02", "function", Map.of("name", "wardrobe_stats", "arguments", "{}")))),
                Map.of("role", "tool", "tool_call_id", "call_01", "content", "{\"items\":[]}"),
                Map.of("role", "tool", "tool_call_id", "call_02", "content", "{\"total\":0}")),
                List.of(), sink);
        assertEquals(List.of("已核对"), sink.text);
        var messages = request.get().path("messages");
        assertEquals(4, messages.size());
        assertEquals(2, messages.get(1).path("tool_calls").size());
        assertEquals("call_02", messages.get(3).path("tool_call_id").asText());
    }

    @Test void reportsRateLimitAndDetectsTruncatedStream() {
        respond(429, "application/json", ex -> write(ex, "{\"error\":{\"message\":\"simulated\"}}"));
        LlmClient client = new SpringAiDeepSeekClient(properties);
        var question = List.of(Map.<String, Object>of("role", "user", "content", "今天穿什么"));
        assertTrue(assertThrows(LlmClient.LlmException.class,
                () -> client.stream(question, List.of(), new Capture())).getMessage().contains("请求过多"));
        server.removeContext("/chat/completions");
        respond(200, "text/event-stream", ex -> write(ex, frame(Map.of("role", "assistant", "content", "一部分"), null)));
        var capture = new Capture();
        assertTrue(assertThrows(LlmClient.LlmException.class,
                () -> client.stream(question, List.of(), capture)).getMessage().contains("提前结束"));
        assertEquals(List.of("一部分"), capture.text);
    }

    @Test void interruptionClosesThisUpstreamExchange() throws Exception {
        var firstText = new CountDownLatch(1);
        var disconnected = new CountDownLatch(1);
        var workerEnded = new CountDownLatch(1);
        respond(200, "text/event-stream", exchange -> {
            try {
                var body = exchange.getResponseBody();
                body.write(frame(Map.of("role", "assistant", "content", "先到达"), null).getBytes(StandardCharsets.UTF_8));
                body.flush();
                var heartbeat = (": " + "padding".repeat(20) + "\n\n").getBytes(StandardCharsets.UTF_8);
                for (int i = 0; i < 180; i++) {
                    Thread.sleep(25);
                    body.write(heartbeat);
                    body.flush();
                }
            } catch (IOException expected) {
                disconnected.countDown();
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
            }
        });
        var client = new SpringAiDeepSeekClient(properties);
        var worker = Executors.newSingleThreadExecutor();
        try {
            var turn = worker.submit(() -> {
                try {
                    client.stream(List.of(Map.of("role", "user", "content", "取消测试")), List.of(), new LlmClient.LlmSink() {
                        public void text(String delta) { firstText.countDown(); }
                        public void toolCall(LlmClient.LlmToolCall call) {}
                    });
                } finally {
                    workerEnded.countDown();
                }
            });
            assertTrue(firstText.await(3, TimeUnit.SECONDS), "Expected the first streaming chunk");
            turn.cancel(true);
            assertTrue(workerEnded.await(2, TimeUnit.SECONDS), "Application generation should stop");
            assertTrue(disconnected.await(3, TimeUnit.SECONDS), "The provider should observe a closed connection");
        } finally {
            worker.shutdownNow();
        }
    }

    private void respond(int status, String contentType, Consumer<HttpExchange> handler) {
        server.createContext("/chat/completions", exchange -> {
            try (exchange) {
                assertEquals("POST", exchange.getRequestMethod());
                request.set(json.readTree(exchange.getRequestBody()));
                exchange.getResponseHeaders().set("Content-Type", contentType);
                exchange.sendResponseHeaders(status, 0);
                handler.accept(exchange);
            } catch (Throwable error) {
                serverFailure.set(error);
            }
        });
    }

    private String frame(Map<String, Object> delta, String reason) {
        var choice = new java.util.LinkedHashMap<String, Object>();
        choice.put("index", 0);
        choice.put("delta", delta);
        choice.put("finish_reason", reason);
        try {
            return "data: " + json.writeValueAsString(Map.of("id", "mock-1", "model", "mock-deepseek",
                    "choices", List.of(choice), "created", 1, "object", "chat.completion.chunk")) + "\n\n";
        } catch (IOException error) {
            throw new AssertionError(error);
        }
    }

    private static void write(HttpExchange exchange, String value) {
        try {
            exchange.getResponseBody().write(value.getBytes(StandardCharsets.UTF_8));
        } catch (IOException error) {
            throw new AssertionError(error);
        }
    }

    private static final class Capture implements LlmClient.LlmSink {
        final List<String> text = new ArrayList<>();
        final List<LlmClient.LlmToolCall> calls = new ArrayList<>();
        public void text(String delta) { text.add(delta); }
        public void toolCall(LlmClient.LlmToolCall call) { calls.add(call); }
    }
}
