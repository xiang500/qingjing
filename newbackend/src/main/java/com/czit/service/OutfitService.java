package com.czit.service;

import com.czit.vo.OutfitVO;

import java.util.List;

/**
 * 穿搭套装业务接口：查询、保存（工作台 / AI 推荐卡）、删除。
 *
 * <p>实现见 {@link com.czit.impl.OutfitServiceImpl}。</p>
 */
public interface OutfitService {

    record SaveOutfitRequest(
            String name,
            List<Long> itemIds,
            String occasion,
            String season,
            String reason,
            Integer score,
            Long recommendationId) {
    }

    record WearResult(OutfitVO outfit, int updatedItems, boolean alreadyRecorded, String date) {}

    List<OutfitVO> list();

    /** 保存一套搭配：只允许使用自己衣橱里的单品。 */
    OutfitVO create(SaveOutfitRequest request);

    /** 保存或复用相同组合，一次穿搭对应一条 wear_log。 */
    WearResult wear(SaveOutfitRequest request);

    /** 删除自己的套装（逻辑删除）。 */
    void delete(long outfitId);
}
