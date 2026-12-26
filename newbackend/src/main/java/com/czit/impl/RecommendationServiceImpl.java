package com.czit.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.czit.common.BizException;
import com.czit.common.ErrorCode;
import com.czit.common.JsonUtils;
import com.czit.common.UserContext;
import com.czit.entity.AiRecommendation;
import com.czit.mapper.AiRecommendationMapper;
import com.czit.service.RecommendationService;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

/**
 * AI 推荐采纳闭环实现。
 */
@Service
public class RecommendationServiceImpl implements RecommendationService {

    private final AiRecommendationMapper recommendationMapper;

    public RecommendationServiceImpl(AiRecommendationMapper recommendationMapper) {
        this.recommendationMapper = recommendationMapper;
    }

    @Override
    public long record(long userId, Long sessionId, Long messageId, String name, List<Long> itemIds, Integer score) {
        AiRecommendation recommendation = new AiRecommendation();
        recommendation.setUserId(userId);
        recommendation.setSessionId(sessionId);
        recommendation.setMessageId(messageId);
        recommendation.setName(name == null || name.isBlank() ? "AI 搭配" : name.trim());
        recommendation.setItemIds(JsonUtils.write(itemIds == null ? List.of() : itemIds));
        recommendation.setScore(score);
        recommendation.setStatus("SHOWN");
        recommendation.setCreatedAt(LocalDateTime.now());
        recommendation.setDeleted(0);
        recommendationMapper.insert(recommendation);
        return recommendation.getId();
    }

    @Override
    public boolean adoptSaved(Long recommendationId, List<Long> itemIds) {
        if (recommendationId == null) return false;
        var row = recommendationMapper.selectOne(new LambdaQueryWrapper<AiRecommendation>()
                .eq(AiRecommendation::getId, recommendationId)
                .eq(AiRecommendation::getUserId, UserContext.requireUserId()).last("FOR UPDATE"));
        if (row == null) return false;
        List<Long> original = JsonUtils.parseLongList(row.getItemIds());
        if (original == null || original.size() != itemIds.size() || !original.containsAll(itemIds)) return false;
        adopt(recommendationId, "SAVE", null);
        return true;
    }

    @Override
    public void adopt(long recommendationId, String action, Long clothingId) {
        long userId = UserContext.requireUserId();
        String normalized = action == null ? "" : action.trim().toUpperCase(java.util.Locale.ROOT);
        if (!List.of("VIEW", "TRY_ON", "SAVE").contains(normalized)) {
            throw new BizException("未知的采纳动作");
        }
        // Board views, fitting results and saves can arrive concurrently. Merge their flags.
        for (int attempt = 0; attempt < 4; attempt++) {
            AiRecommendation row = recommendationMapper.selectById(recommendationId);
            if (row == null || !Long.valueOf(userId).equals(row.getUserId())) {
                throw new BizException(ErrorCode.NOT_FOUND, "推荐记录不存在");
            }
            if ("TRY_ON".equals(normalized)) {
                List<Long> ids = JsonUtils.parseLongList(row.getItemIds());
                if (clothingId == null || ids == null || !ids.contains(clothingId)) {
                    throw new BizException("试穿单品不属于这条推荐");
                }
            }
            String old = row.getStatus();
            boolean viewed = old.contains("VIEW") || "VIEW".equals(normalized);
            boolean tried = old.contains("CAM") || "TRY_ON".equals(normalized);
            boolean saved = old.contains("SAVE") || "SAVE".equals(normalized);
            boolean historical = old.equals("TRY_ON") || old.contains("OLD");
            var flags = new java.util.StringJoiner("_");
            if (viewed) flags.add("VIEW");
            if (tried) flags.add("CAM");
            else if (historical) flags.add("OLD");
            if (saved) flags.add("SAVE");
            String next = flags.toString();
            if (old.equals(next)) return;
            int changed = recommendationMapper.update(null, new LambdaUpdateWrapper<AiRecommendation>()
                    .eq(AiRecommendation::getId, recommendationId)
                    .eq(AiRecommendation::getUserId, userId)
                    .eq(AiRecommendation::getStatus, old)
                    .set(AiRecommendation::getStatus, next));
            if (changed > 0) return;
        }
        throw new BizException("推荐状态繁忙，请稍后再试");
    }

    @Override
    public AdoptionStats stats(long userId) {
        List<AiRecommendation> all = recommendationMapper.selectList(
                new LambdaQueryWrapper<AiRecommendation>().eq(AiRecommendation::getUserId, userId));
        List<AiRecommendation> displayable = all.stream().filter(item -> {
            var ids = JsonUtils.parseLongList(item.getItemIds());
            return ids != null && !ids.isEmpty();
        }).toList();
        long shown = displayable.size();
        long adopted = 0, viewed = 0, tried = 0, saved = 0;
        for (AiRecommendation row : displayable) {
            String status = row.getStatus();
            if (status.contains("VIEW")) viewed++;
            if (status.contains("CAM")) tried++;
            if (status.contains("SAVE")) saved++;
            if (status.contains("CAM") || status.contains("SAVE") || status.contains("OLD")
                    || "TRY_ON".equals(status)) adopted++;
        }
        double rate = shown == 0 ? 0d : Math.round(adopted * 1000.0 / shown) / 10.0;
        return new AdoptionStats(shown, adopted, rate, viewed, tried, saved);
    }
}
