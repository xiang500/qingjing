package com.czit.service;

import java.util.List;

/**
 * AI 推荐采纳闭环：记录每次推荐曝光，以及用户是否真的试穿 / 保存。
 *
 * <p>实现见 {@link com.czit.impl.RecommendationServiceImpl}。</p>
 */
public interface RecommendationService {

    /** 曝光 / 采纳统计 */
    record AdoptionStats(long shown, long adopted, double rate, long viewed, long tried, long saved) {
    }

    /** 记录一次推荐曝光，返回推荐记录 ID（会随 SSE recommendation 事件下发）。 */
    long record(long userId, Long sessionId, Long messageId, String name, List<Long> itemIds, Integer score);

    /** VIEW 仅记录查看。TRY_ON 附带实际试穿的单品 ID。SAVE 在套装保存成功后记录。 */
    void adopt(long recommendationId, String action, Long clothingId);

    /** 只有整套与推荐一致才计入保存，局部改动后的旧推荐不计入。 */
    boolean adoptSaved(Long recommendationId, List<Long> itemIds);

    AdoptionStats stats(long userId);
}
