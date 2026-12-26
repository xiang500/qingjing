package com.czit.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.czit.ai.LlmClient;
import com.czit.ai.LlmRouter;
import com.czit.ai.OutfitAgent;
import com.czit.ai.OutfitKnowledge;
import com.czit.ai.WardrobeStylist;
import com.czit.ai.tool.AgentToolRegistry;
import com.czit.common.BizException;
import com.czit.common.Result;
import com.czit.common.UserContext;
import com.czit.entity.ChatSession;
import com.czit.service.ChatService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * AI 穿搭顾问：SSE 流式对话 + 会话历史。
 *
 * <p>事件协议：meta → status* → delta* → recommendation? → done；异常走 error。</p>
 */
@RestController
@RequestMapping("/api/ai")
public class AiChatController {

    private static final Logger log = LoggerFactory.getLogger(AiChatController.class);

    private final ChatService chatService;
    private final OutfitAgent outfitAgent;
    private final WardrobeStylist stylist;
    private final LlmRouter llmRouter;
    private final AgentToolRegistry toolRegistry;
    private final OutfitKnowledge knowledge;
    private final ExecutorService aiExecutor;
    private final ObjectMapper objectMapper;
    private final ScheduledExecutorService aiHeartbeat;
    private final Map<TurnKey, Runnable> activeTurns = new ConcurrentHashMap<>();

    private record TurnKey(long userId, UUID requestId) { }

    public AiChatController(ChatService chatService,
                            OutfitAgent outfitAgent,
                            WardrobeStylist stylist,
                            LlmRouter llmRouter,
                            AgentToolRegistry toolRegistry,
                            OutfitKnowledge knowledge,
                            ExecutorService aiExecutor,
                            ScheduledExecutorService aiHeartbeat,
                            ObjectMapper objectMapper) {
        this.chatService = chatService;
        this.outfitAgent = outfitAgent;
        this.stylist = stylist;
        this.llmRouter = llmRouter;
        this.toolRegistry = toolRegistry;
        this.knowledge = knowledge;
        this.aiExecutor = aiExecutor;
        this.objectMapper = objectMapper;
        this.aiHeartbeat = aiHeartbeat;
    }

    public record ChatRequest(Long sessionId, String message, String scene, Boolean offline, UUID requestId,
                              WardrobeStylist.Adjustment adjustment) {
    }

    @PostMapping(value = "/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@RequestBody ChatRequest request) {
        long userId = UserContext.requireUserId();
        if (request == null || request.message() == null || request.message().isBlank()) {
            throw new BizException("想说点什么？先输入你的问题吧");
        }
        String question = request.message().trim();
        if (question.length() > 2000) throw new BizException("每条消息最多 2000 个字符");
        SseEmitter emitter = new SseEmitter(180_000L);
        var task = new AtomicReference<Future<?>>();
        var heartbeat = new AtomicReference<Future<?>>();
        var closed = new AtomicBoolean(false);
        TurnKey key = request.requestId() == null ? null : new TurnKey(userId, request.requestId());
        var registered = new AtomicReference<Runnable>();
        Runnable cancel = () -> {
            closed.set(true);
            if (key != null && registered.get() != null) activeTurns.remove(key, registered.get());
            Future<?> work = task.get();
            if (work != null) work.cancel(true);
            Future<?> beat = heartbeat.get();
            if (beat != null) beat.cancel(false);
        };
        if (key != null) {
            Runnable close = () -> { cancel.run(); emitter.complete(); };
            registered.set(close);
            if (activeTurns.putIfAbsent(key, close) != null) throw new BizException("该请求已在生成");
        }
        emitter.onCompletion(cancel);
        emitter.onError(error -> cancel.run());
        emitter.onTimeout(() -> {
            if (closed.compareAndSet(false, true)) emitError(emitter, "生成超时，请重试");
            cancel.run();
            emitter.complete();
        });

        try {
            heartbeat.set(aiHeartbeat.scheduleAtFixedRate(() -> {
                if (closed.get()) return;
                try {
                    emitter.send(SseEmitter.event().comment("keep-alive"));
                } catch (IOException | IllegalStateException ex) {
                    cancel.run();
                }
            }, 8, 8, TimeUnit.SECONDS));
            Future<?> work = aiExecutor.submit(() -> {
                UserContext.set(userId);
                try {
                    runTurn(emitter, request, question, userId, closed);
                } finally {
                    Future<?> beat = heartbeat.get();
                    if (beat != null) beat.cancel(false);
                    if (key != null && registered.get() != null) activeTurns.remove(key, registered.get());
                }
            });
            task.set(work);
            if (closed.get() && !work.isDone()) work.cancel(true);
        } catch (RejectedExecutionException ex) {
            if (closed.compareAndSet(false, true)) emitError(emitter, "穿搭顾问正忙，请稍后重试");
            cancel.run();
            emitter.complete();
        }
        return emitter;
    }

    private void runTurn(SseEmitter emitter, ChatRequest request, String question, long userId,
                         AtomicBoolean closed) {
        Long sessionId = null;
        boolean saved = false;
        StringBuilder partial = new StringBuilder();
        try {
            if (closed.get()) return;
            ChatSession session = chatService.ensureSession(userId, request.sessionId(), request.scene(), question);
            sessionId = session.getId();
            List<Map<String, Object>> history = request.adjustment() == null ? chatService.history(sessionId, 8) : List.of();
            chatService.append(sessionId, "user", question, null, null);

            boolean remote = llmRouter.isRemote() && !Boolean.TRUE.equals(request.offline());
            LlmClient client = remote ? llmRouter.active() : llmRouter.offline();
            emitMeta(emitter, sessionId, remote ? llmRouter.describe() : llmRouter.offlineDescription());
            var listener = new OutfitAgent.Listener() {
                @Override public void status(String phase, String text) {
                    if (closed.get()) throw new ClientGoneException();
                    emit(emitter, "status", Map.of("phase", phase, "text", text));
                }
                @Override public void delta(String text) {
                    if (closed.get()) throw new ClientGoneException();
                    emit(emitter, "delta", Map.of("text", text));
                    partial.append(text);
                }
            };

            OutfitAgent.Result result;
            try {
                result = request.adjustment() == null
                        ? outfitAgent.run(client, userId, question, history, listener)
                        : stylist.adjust(userId, request.adjustment(), remote ? client : null, listener);
            } catch (LlmClient.LlmException ex) {
                if (!remote || !partial.isEmpty() || closed.get() || Thread.currentThread().isInterrupted()) throw ex;
                log.warn("在线模型未开始输出，当前请求使用本地搭配策略: {}", ex.getMessage());
                emitMeta(emitter, sessionId, llmRouter.offlineDescription());
                listener.status("fallback", "在线顾问暂不可用，已切换到本地搭配策略");
                result = request.adjustment() == null
                        ? outfitAgent.run(llmRouter.offline(), userId, question, history, listener)
                        : stylist.adjust(userId, request.adjustment(), null, listener);
            }

            if (closed.get()) throw new ClientGoneException();
            var completed = chatService.finishTurn(userId, sessionId, result.content(),
                    result.usedTools(), result.recommendation());
            saved = true;
            if (completed.recommendation() != null) {
                emit(emitter, "recommendation", Map.of("recommendation", completed.recommendation()));
            }
            if (closed.compareAndSet(false, true)) {
                emit(emitter, "done", Map.of("sessionId", sessionId, "messageId", completed.messageId(),
                        "tools", result.usedTools()));
            }
        } catch (RuntimeException ex) {
            boolean interrupted = Thread.interrupted();
            if (!(ex instanceof ClientGoneException) && !closed.get() && !interrupted) {
                if (ex instanceof LlmClient.LlmException || ex instanceof BizException) {
                    log.warn("穿搭建议未完成: {}", ex.getMessage());
                } else {
                    log.error("保存或生成穿搭建议失败", ex);
                }
            }
            if (!saved && sessionId != null && !partial.isEmpty()) {
                try {
                    chatService.append(sessionId, "assistant", partial + "\n\n（本次生成被中断）", null, null);
                } catch (RuntimeException persistError) {
                    log.warn("中断内容保存失败", persistError);
                }
            }
            if (!interrupted && !(ex instanceof ClientGoneException) && closed.compareAndSet(false, true)) {
                emitError(emitter, friendlyMessage(ex));
            }
        } finally {
            closed.set(true);
            UserContext.clear();
            emitter.complete();
        }
    }

    private void emitMeta(SseEmitter emitter, long sessionId, String provider) {
        emit(emitter, "meta", Map.of("sessionId", sessionId, "provider", provider,
                "tools", toolRegistry.names(), "knowledgeChunks", knowledge.size()));
    }

    @DeleteMapping("/requests/{requestId}")
    public Result cancelTurn(@PathVariable UUID requestId) {
        Runnable cancel = activeTurns.get(new TurnKey(UserContext.requireUserId(), requestId));
        if (cancel != null) cancel.run();
        return Result.ok();
    }

    @GetMapping("/sessions")
    public Result sessions() {
        long userId = UserContext.requireUserId();
        List<Map<String, Object>> list = chatService.sessions(userId).stream().map(session -> {
            Map<String, Object> view = new LinkedHashMap<>();
            view.put("id", session.getId());
            view.put("title", session.getTitle());
            view.put("scene", session.getScene());
            view.put("updatedAt", session.getUpdatedAt());
            return view;
        }).toList();
        return Result.ok(list);
    }

    @GetMapping("/sessions/{id}/messages")
    public Result messages(@PathVariable long id) {
        return Result.ok(chatService.messages(id, UserContext.requireUserId()));
    }

    @DeleteMapping("/sessions/{id}")
    public Result deleteSession(@PathVariable long id) {
        chatService.delete(id, UserContext.requireUserId());
        return Result.ok();
    }

    public record RenameRequest(String title) {
    }

    @PatchMapping("/sessions/{id}")
    public Result renameSession(@PathVariable long id, @RequestBody RenameRequest request) {
        chatService.rename(id, UserContext.requireUserId(), request == null ? null : request.title());
        return Result.ok();
    }

    @GetMapping("/status")
    public Result status() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("provider", llmRouter.describe());
        body.put("remote", llmRouter.isRemote());
        body.put("tools", toolRegistry.names());
        body.put("knowledgeChunks", knowledge.size());
        return Result.ok(body);
    }

    private void emit(SseEmitter emitter, String event, Object data) {
        try {
            emitter.send(SseEmitter.event().name(event)
                    .data(objectMapper.writeValueAsString(data), MediaType.TEXT_PLAIN));
        } catch (IOException | IllegalStateException ex) {
            throw new ClientGoneException();
        }
    }

    private void emitError(SseEmitter emitter, String message) {
        try {
            emitter.send(SseEmitter.event().name("error")
                    .data(objectMapper.writeValueAsString(Map.of("message", message)), MediaType.TEXT_PLAIN));
        } catch (Exception ignored) {
            // 客户端已断开，无需再通知
        }
    }

    private String friendlyMessage(RuntimeException ex) {
        if (ex instanceof ClientGoneException) {
            return "客户端已断开";
        }
        if (ex instanceof LlmClient.LlmException) {
            return ex.getMessage() + "，也可以用本地策略重试";
        }
        return ex instanceof BizException ? ex.getMessage() : "生成失败，请稍后重试";
    }

    private static class ClientGoneException extends RuntimeException {
        ClientGoneException() {
            super("client gone");
        }
    }
}
