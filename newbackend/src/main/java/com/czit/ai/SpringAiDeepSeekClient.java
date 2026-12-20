package com.czit.ai;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.ChatClientAttributes;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.deepseek.DeepSeekChatModel;
import org.springframework.ai.deepseek.DeepSeekChatOptions;
import org.springframework.ai.deepseek.api.DeepSeekApi;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import org.springframework.web.reactive.function.client.WebClientRequestException;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import reactor.netty.Connection;
import reactor.netty.http.client.HttpClient;

/** Spring AI owns the vendor protocol. OutfitAgent remains the sole tool executor. */
public final class SpringAiDeepSeekClient implements LlmClient {
    private static final Object HTTP_EXCHANGE = new Object();
    private final ChatClient client;
    private final AiProperties properties;

    public SpringAiDeepSeekClient(AiProperties properties) {
        this.properties = properties;
        String baseUrl = properties.getBaseUrl().strip().replaceFirst("/+$", "");
        HttpClient transport = HttpClient.newConnection()
                .doOnRequest((request, connection) -> {
                    Exchange exchange = request.currentContextView().getOrDefault(HTTP_EXCHANGE, null);
                    if (exchange != null) exchange.attach(connection);
                });
        var api = DeepSeekApi.builder().baseUrl(baseUrl).apiKey(properties.getApiKey())
                .completionsPath("/chat/completions")
                .webClientBuilder(WebClient.builder().clientConnector(new ReactorClientHttpConnector(transport)))
                .build();
        this.client = ChatClient.builder(DeepSeekChatModel.builder().deepSeekApi(api).build()).build();
    }

    @Override
    public String name() {
        return "spring-ai-deepseek";
    }

    @Override
    public void stream(List<Map<String, Object>> messages, List<Map<String, Object>> tools, LlmSink sink) {
        try {
            var options = DeepSeekChatOptions.builder().model(properties.getModel())
                    .temperature(properties.getTemperature()).maxTokens(properties.getMaxTokens());
            // DeepSeek thinking mode can require replaying reasoning_content during a tool round.
            // This adapter uses the provider's non-thinking mode and keeps only user-visible messages.
            options.disableThinking();
            if (tools != null && !tools.isEmpty()) {
                options.tools(tools.stream().map(SpringAiDeepSeekClient::definition).toList()).toolChoice("auto");
            }
            Exchange exchange = new Exchange();
            var responses = client.prompt().messages(toSpringMessages(messages)).options(options)
                    .advisors(spec -> spec.param(ChatClientAttributes.TOOL_CALLING_ADVISOR_AUTO_REGISTER.getKey(), false))
                    .stream().chatResponse().contextWrite(context -> context.put(HTTP_EXCHANGE, exchange))
                    .timeout(Duration.ofSeconds(properties.getTimeoutSeconds()));
            Set<String> toolIds = new HashSet<>();
            boolean finished = false;
            // Iterate on the application executor. Closing the stream cancels the upstream subscription.
            try (Stream<ChatResponse> stream = responses.toStream(32)) {
                var iterator = stream.iterator();
                while (iterator.hasNext()) {
                    if (Thread.currentThread().isInterrupted()) {
                        throw new LlmException("生成已停止");
                    }
                    var generation = iterator.next().getResult();
                    if (generation == null) continue;
                    String reason = generation.getMetadata().getFinishReason();
                    if (reason != null && !reason.isBlank()) {
                        finished = true;
                        if ("LENGTH".equalsIgnoreCase(reason)) {
                            throw new LlmException("模型回复超过长度限制，请缩短问题后重试");
                        }
                        if ("CONTENT_FILTER".equalsIgnoreCase(reason)) {
                            throw new LlmException("模型未能完成这次回复，请换个问法");
                        }
                        if (!"STOP".equalsIgnoreCase(reason) && !"TOOL_CALLS".equalsIgnoreCase(reason)) {
                            throw new LlmException("模型未能完成这次回复，请重试");
                        }
                    }
                    var output = generation.getOutput();
                    if (output.getText() != null && !output.getText().isEmpty()) {
                        sink.text(output.getText());
                    }
                    for (var call : output.getToolCalls()) {
                        if (call.id() != null && call.name() != null && toolIds.add(call.id())) {
                            sink.toolCall(new LlmToolCall(call.id(), call.name(), call.arguments()));
                        }
                    }
                }
            } finally {
                exchange.close();
            }
            // A provider finish reason is required even when tool metadata arrives first.
            if (!finished) {
                throw new LlmException("在线模型连接提前结束，请重试");
            }
        } catch (WebClientResponseException ex) {
            int status = ex.getStatusCode().value();
            String message = switch (status) {
                case 401, 403 -> "在线模型认证失败";
                case 429 -> "在线模型请求过多，请稍后重试";
                default -> "在线模型暂时不可用";
            };
            throw new LlmException(message, ex);
        } catch (WebClientRequestException ex) {
            throw new LlmException("无法连接在线模型，请检查网络或模型地址", ex);
        } catch (LlmException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            // Propagate callbacks (including client disconnect) unchanged.
            if (Thread.currentThread().isInterrupted()) throw ex;
            if (ex.getCause() instanceof java.util.concurrent.TimeoutException) {
                throw new LlmException("在线模型响应超时，请稍后重试", ex);
            }
            throw ex;
        }
    }

    // Close only this round's transport if the SSE decoder is still draining it after cancellation.
    private static final class Exchange {
        private final AtomicReference<Connection> connection = new AtomicReference<>();
        private final AtomicBoolean closed = new AtomicBoolean();
        void attach(Connection value) {
            connection.set(value);
            if (closed.get()) value.dispose();
        }
        void close() {
            closed.set(true);
            Connection current = connection.getAndSet(null);
            if (current != null) current.dispose();
        }
    }

    private static DeepSeekApi.FunctionTool definition(Map<String, Object> schema) {
        if (!(schema.get("function") instanceof Map<?, ?> function)) {
            throw new IllegalArgumentException("Missing function schema");
        }
        Map<String, Object> parameters = new HashMap<>();
        if (function.get("parameters") instanceof Map<?, ?> map) {
            map.forEach((key, value) -> parameters.put(key.toString(), value));
        }
        return new DeepSeekApi.FunctionTool(new DeepSeekApi.FunctionTool.Function(
                string(function, "description"), string(function, "name"), parameters, null));
    }

    static List<Message> toSpringMessages(List<Map<String, Object>> source) {
        List<Message> result = new ArrayList<>();
        List<ToolResponseMessage.ToolResponse> responses = new ArrayList<>();
        Map<String, String> toolNames = new HashMap<>();
        for (var entry : source) {
            String role = string(entry, "role");
            String content = string(entry, "content");
            if ("tool".equals(role)) {
                String id = string(entry, "tool_call_id");
                responses.add(new ToolResponseMessage.ToolResponse(id, toolNames.getOrDefault(id, "tool"), content));
                continue;
            }
            flushResponses(result, responses);
            switch (role) {
                case "system" -> result.add(new SystemMessage(content));
                case "user" -> result.add(new UserMessage(content));
                case "assistant" -> {
                    List<AssistantMessage.ToolCall> calls = new ArrayList<>();
                    if (entry.get("tool_calls") instanceof List<?> entries) {
                        for (Object item : entries) {
                            if (item instanceof Map<?, ?> call && call.get("function") instanceof Map<?, ?> function) {
                                String id = string(call, "id");
                                String name = string(function, "name");
                                toolNames.put(id, name);
                                calls.add(new AssistantMessage.ToolCall(id, "function", name, string(function, "arguments")));
                            }
                        }
                    }
                    result.add(AssistantMessage.builder().content(content).toolCalls(calls).build());
                }
                default -> throw new IllegalArgumentException("Unsupported chat role");
            }
        }
        flushResponses(result, responses);
        return result;
    }

    private static void flushResponses(List<Message> result, List<ToolResponseMessage.ToolResponse> responses) {
        if (!responses.isEmpty()) {
            result.add(ToolResponseMessage.builder().responses(List.copyOf(responses)).build());
            responses.clear();
        }
    }

    private static String string(Map<?, ?> source, String key) {
        Object value = source.get(key);
        return value == null ? "" : value.toString();
    }
}
