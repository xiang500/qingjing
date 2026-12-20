package com.czit.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.czit.common.BizException;
import com.czit.common.ErrorCode;
import com.czit.common.JsonUtils;
import com.czit.entity.ChatMessage;
import com.czit.entity.ChatSession;
import com.czit.mapper.ChatMessageMapper;
import com.czit.mapper.ChatSessionMapper;
import com.czit.service.ChatService;
import com.czit.service.RecommendationService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 对话会话与消息的读写实现。
 *
 * <p>历史只回传 user/assistant 的自然语言，工具调用轨迹与结构化推荐单独存 JSON 列，
 * 避免把 prompt 撑爆。</p>
 */
@Service
public class ChatServiceImpl implements ChatService {

    private final ChatSessionMapper sessionMapper;
    private final ChatMessageMapper messageMapper;
    private final ObjectMapper objectMapper;
    private final RecommendationService recommendationService;

    public ChatServiceImpl(ChatSessionMapper sessionMapper,
                           ChatMessageMapper messageMapper,
                           ObjectMapper objectMapper, RecommendationService recommendationService) {
        this.sessionMapper = sessionMapper;
        this.messageMapper = messageMapper;
        this.objectMapper = objectMapper;
        this.recommendationService = recommendationService;
    }

    @Override
    @Transactional
    public ChatSession ensureSession(long userId, Long sessionId, String scene, String firstMessage) {
        if (sessionId != null) {
            ChatSession existing = sessionMapper.selectById(sessionId);
            if (existing == null || existing.getUserId() == null || existing.getUserId() != userId) {
                throw new BizException(ErrorCode.NOT_FOUND, "会话不存在，请新建会话");
            }
            return existing;
        }
        ChatSession session = new ChatSession();
        session.setUserId(userId);
        session.setScene("MIRROR".equals(scene) || "COMMUNITY".equals(scene) ? scene : "WARDROBE");
        session.setTitle(titleOf(firstMessage));
        session.setDeleted(0);
        sessionMapper.insert(session);
        return session;
    }

    @Override
    public List<Map<String, Object>> history(long sessionId, int limit) {
        List<ChatMessage> messages = messageMapper.selectList(new LambdaQueryWrapper<ChatMessage>()
                .eq(ChatMessage::getSessionId, sessionId)
                .in(ChatMessage::getRole, List.of("user", "assistant"))
                .orderByDesc(ChatMessage::getId)
                .last("limit " + Math.max(1, Math.min(20, limit))));
        List<Map<String, Object>> result = new ArrayList<>();
        for (int i = messages.size() - 1; i >= 0; i--) {
            ChatMessage message = messages.get(i);
            if (message.getContent() == null || message.getContent().isBlank()) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("role", message.getRole());
            item.put("content", message.getContent());
            result.add(item);
        }
        return result;
    }

    @Override
    @Transactional
    public Long append(long sessionId, String role, String content, String toolCalls, String recommendation) {
        ChatMessage message = new ChatMessage();
        message.setSessionId(sessionId);
        message.setRole(role);
        message.setContent(content);
        message.setToolCalls(toolCalls);
        message.setRecommendation(recommendation);
        messageMapper.insert(message);

        ChatSession next = new ChatSession();
        next.setId(sessionId);
        next.setUpdatedAt(LocalDateTime.now());
        sessionMapper.updateById(next);
        return message.getId();
    }

    @Override
    @Transactional
    public CompletedTurn finishTurn(long userId, long sessionId, String content, List<String> tools,
                                    Map<String, Object> recommendation) {
        ChatSession session = sessionMapper.selectById(sessionId);
        if (session == null || session.getUserId() == null || session.getUserId() != userId) {
            throw new BizException(ErrorCode.NOT_FOUND, "会话不存在");
        }
        long messageId = append(sessionId, "assistant", content, JsonUtils.write(tools), null);
        if (recommendation == null) return new CompletedTurn(messageId, null);

        List<Long> ids = new ArrayList<>();
        if (recommendation.get("items") instanceof List<?> items) {
            for (Object item : items) {
                if (item instanceof Map<?, ?> map && map.get("id") instanceof Number number) {
                    ids.add(number.longValue());
                }
            }
        }
        if (ids.isEmpty()) return new CompletedTurn(messageId, null);
        Integer score = recommendation.get("score") instanceof Number number ? number.intValue() : null;
        long id = recommendationService.record(userId, sessionId, messageId,
                String.valueOf(recommendation.getOrDefault("name", "AI 搭配")), ids, score);
        Map<String, Object> body = new LinkedHashMap<>(recommendation);
        body.put("recommendationId", id);
        String json = JsonUtils.write(body);
        if (json == null) throw new IllegalStateException("Recommendation serialization failed");
        ChatMessage patch = new ChatMessage();
        patch.setId(messageId);
        patch.setRecommendation(json);
        if (messageMapper.updateById(patch) != 1) {
            throw new IllegalStateException("Recommendation message update failed");
        }
        return new CompletedTurn(messageId, body);
    }

    @Override
    public List<ChatSession> sessions(long userId) {
        return sessionMapper.selectList(new LambdaQueryWrapper<ChatSession>()
                .eq(ChatSession::getUserId, userId)
                .orderByDesc(ChatSession::getUpdatedAt)
                .last("limit 20"));
    }

    @Override
    public List<Map<String, Object>> messages(long sessionId, long userId) {
        ChatSession session = sessionMapper.selectById(sessionId);
        if (session == null || session.getUserId() == null || session.getUserId() != userId) {
            throw new BizException(ErrorCode.NOT_FOUND, "会话不存在");
        }
        List<ChatMessage> messages = messageMapper.selectList(new LambdaQueryWrapper<ChatMessage>()
                .eq(ChatMessage::getSessionId, sessionId)
                .orderByAsc(ChatMessage::getId));
        return messages.stream().map(message -> {
            Map<String, Object> view = new LinkedHashMap<>();
            view.put("id", message.getId());
            view.put("role", message.getRole());
            view.put("content", message.getContent());
            view.put("createdAt", message.getCreatedAt());
            if (message.getRecommendation() != null && !message.getRecommendation().isBlank()) {
                try {
                    Map<String, Object> recommendation = objectMapper.readValue(message.getRecommendation(), new TypeReference<>() {});
                    if (recommendation != null && recommendation.get("items") instanceof List<?> items && !items.isEmpty()) {
                        view.put("recommendation", recommendation);
                    }
                } catch (Exception ignored) {
                    // 脏数据直接忽略，不影响历史回放
                }
            }
            return view;
        }).toList();
    }

    @Override
    @Transactional
    public void delete(long sessionId, long userId) {
        ChatSession session = sessionMapper.selectById(sessionId);
        if (session == null || session.getUserId() == null || session.getUserId() != userId) {
            throw new BizException(ErrorCode.NOT_FOUND, "会话不存在");
        }
        sessionMapper.deleteById(sessionId);
    }

    @Override
    @Transactional
    public void rename(long sessionId, long userId, String title) {
        ChatSession session = sessionMapper.selectById(sessionId);
        if (session == null || session.getUserId() == null || session.getUserId() != userId) {
            throw new BizException(ErrorCode.NOT_FOUND, "会话不存在");
        }
        String trimmed = title == null ? "" : title.trim();
        if (trimmed.isEmpty()) {
            throw new BizException("会话名称不能为空");
        }
        if (trimmed.length() > 30) {
            trimmed = trimmed.substring(0, 30);
        }
        session.setTitle(trimmed);
        session.setUpdatedAt(LocalDateTime.now());
        sessionMapper.updateById(session);
    }

    private String titleOf(String content) {
        if (content == null || content.isBlank()) {
            return "新的穿搭咨询";
        }
        String trimmed = content.replaceAll("\\s+", " ").trim();
        return trimmed.length() <= 18 ? trimmed : trimmed.substring(0, 18) + "…";
    }
}
