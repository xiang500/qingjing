package com.czit.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.czit.common.BizException;
import com.czit.common.ErrorCode;
import com.czit.common.JsonUtils;
import com.czit.common.UserContext;
import com.czit.entity.Clothing;
import com.czit.entity.Outfit;
import com.czit.entity.WearLog;
import com.czit.mapper.ClothingMapper;
import com.czit.mapper.OutfitMapper;
import com.czit.mapper.WearLogMapper;
import com.czit.service.OutfitService;
import com.czit.service.RecommendationService;
import com.czit.vo.OutfitVO;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 穿搭套装实现：查询、保存（工作台 / AI 推荐卡）、删除。
 */
@Service
public class OutfitServiceImpl implements OutfitService {

    private final OutfitMapper outfitMapper;
    private final ClothingMapper clothingMapper;
    private final WearLogMapper wearLogs;
    private final RecommendationService recommendations;

    public OutfitServiceImpl(OutfitMapper outfitMapper, ClothingMapper clothingMapper,
                             WearLogMapper wearLogs, RecommendationService recommendations) {
        this.outfitMapper = outfitMapper;
        this.clothingMapper = clothingMapper;
        this.wearLogs = wearLogs;
        this.recommendations = recommendations;
    }

    @Override
    public List<OutfitVO> list() {
        long userId = UserContext.requireUserId();
        List<Outfit> outfits = outfitMapper.selectList(new LambdaQueryWrapper<Outfit>()
                .eq(Outfit::getUserId, userId)
                .orderByDesc(Outfit::getCreatedAt).orderByDesc(Outfit::getId));

        if (outfits.isEmpty()) {
            return List.of();
        }
        Map<Long, Clothing> clothingById = loadClothing(outfits.stream()
                .flatMap(outfit -> JsonUtils.parseLongList(outfit.getItemIds()).stream())
                .distinct()
                .toList());
        return outfits.stream().map(outfit -> toVO(outfit, clothingById)).toList();
    }

    @Override
    @Transactional
    public OutfitVO create(SaveOutfitRequest request) {
        return save(request, false).outfit();
    }

    @Override
    @Transactional
    public WearResult wear(SaveOutfitRequest request) {
        return save(request, true);
    }

    private WearResult save(SaveOutfitRequest request, boolean wear) {
        long userId = UserContext.requireUserId();
        if (request == null) {
            throw new BizException("参数不能为空");
        }
        String name = request.name() == null ? "" : request.name().trim();
        if (name.isEmpty()) {
            throw new BizException("给这套搭配起个名字吧");
        }
        if (name.length() > 60) {
            throw new BizException("套装名称最多 60 字");
        }
        List<Long> itemIds = request.itemIds();
        if (itemIds == null || itemIds.isEmpty()) {
            throw new BizException("至少选择一件单品");
        }
        if (itemIds.size() > 12 || itemIds.stream().anyMatch(id -> id == null || id <= 0)
                || new HashSet<>(itemIds).size() != itemIds.size()) {
            throw new BizException("请提交 1 到 12 件不重复的衣橱单品");
        }
        if ((request.occasion() != null && request.occasion().length() > 32)
                || (request.season() != null && request.season().length() > 16)
                || (request.score() != null && (request.score() < 0 || request.score() > 100))) {
            throw new BizException("场合、季节或评分格式不正确");
        }
        // 按固定次序锁住本人单品。并发点击在读取穿着日期和查找同款套装前就会排队。
        List<Clothing> owned = clothingMapper.selectList(new LambdaQueryWrapper<Clothing>()
                .eq(Clothing::getUserId, userId).in(Clothing::getId, itemIds)
                .orderByAsc(Clothing::getId).last("FOR UPDATE"));
        Map<Long, Clothing> clothingById = owned.stream().collect(Collectors.toMap(Clothing::getId, item -> item));
        if (clothingById.size() != itemIds.size() || !clothingById.keySet().containsAll(itemIds) ||
                owned.stream().anyMatch(item -> !Long.valueOf(userId).equals(item.getUserId()))) {
            throw new BizException(ErrorCode.NOT_FOUND, "部分单品不存在或不在你的衣橱里");
        }
        if (wear) {
            var categories = owned.stream().map(Clothing::getCategory).collect(Collectors.toSet());
            if (categories.size() != owned.size() || categories.contains("DRESS") &&
                    (categories.contains("TOP") || categories.contains("BOTTOM"))) {
                throw new BizException("衣物类别有冲突，请回工作台调整后再记录");
            }
        }
        boolean fromRecommendation = recommendations.adoptSaved(request.recommendationId(), itemIds);
        List<Outfit> matches = wear ? matchingOutfits(userId, itemIds) : List.of();
        Outfit outfit = matches.isEmpty()
                ? insertOutfit(userId, request, name, itemIds, clothingById, fromRecommendation)
                : matches.get(0);
        OutfitVO view = toVO(outfit, clothingById);
        if (!wear) return new WearResult(view, 0, false, null);

        LocalDateTime now = LocalDateTime.now(ZoneId.of("Asia/Shanghai"));
        LocalDate today = now.toLocalDate();
        // 同一组衣服可能曾按不同名字或顺序保存，重试时按单品集合去重。
        if (!matches.isEmpty() && wearLogs.selectCount(new LambdaQueryWrapper<WearLog>()
                .eq(WearLog::getUserId, userId).eq(WearLog::getWornDate, today)
                .in(WearLog::getOutfitId, matches.stream().map(Outfit::getId).toList())) > 0) {
            return new WearResult(view, 0, true, today.toString());
        }
        int updated = 0;
        for (Clothing item : owned) {
            // 当天换外套、保留下装时，下装不重复计数。
            if (today.equals(item.getLastWornAt())) continue;
            Clothing patch = new Clothing();
            patch.setId(item.getId());
            patch.setWearCount((item.getWearCount() == null ? 0 : item.getWearCount()) + 1);
            patch.setLastWornAt(today);
            if (clothingMapper.updateById(patch) != 1) throw new BizException("衣物已变化，请重试");
            updated++;
        }
        WearLog log = new WearLog();
        log.setUserId(userId);
        log.setOutfitId(outfit.getId());
        log.setWornDate(today);
        log.setOccasion(trimToNull(request.occasion()) == null ? outfit.getOccasion() : request.occasion().trim());
        log.setCreatedAt(now);
        if (wearLogs.insert(log) != 1) throw new BizException("穿着记录未保存，请重试");
        return new WearResult(view, updated, false, today.toString());
    }

    private List<Outfit> matchingOutfits(long userId, List<Long> ids) {
        // MySQL 的 JSON 数组按元素比较，不依赖序列化后的空白或排列次序。
        return outfitMapper.selectList(new LambdaQueryWrapper<Outfit>().eq(Outfit::getUserId, userId)
                .apply("JSON_LENGTH(item_ids) = {0} AND JSON_CONTAINS(item_ids, {1})", ids.size(), JsonUtils.write(ids))
                .orderByDesc(Outfit::getId));
    }

    private Outfit insertOutfit(long userId, SaveOutfitRequest request, String name, List<Long> itemIds,
                                Map<Long, Clothing> clothingById, boolean fromRecommendation) {
        Outfit outfit = new Outfit();
        outfit.setUserId(userId);
        outfit.setName(name);
        outfit.setCoverUrl(clothingById.get(itemIds.get(0)).getImageUrl());
        outfit.setOccasion(trimToNull(request.occasion()));
        outfit.setSeason(trimToNull(request.season()));
        outfit.setItemIds(JsonUtils.write(itemIds));
        outfit.setScore(request.score());
        outfit.setAiGenerated(fromRecommendation);
        outfit.setAiReason(trimToNull(request.reason()));
        outfit.setDeleted(0);
        if (outfitMapper.insert(outfit) != 1) throw new BizException("套装未保存，请重试");
        return outfit;
    }

    @Override
    @Transactional
    public void delete(long outfitId) {
        long userId = UserContext.requireUserId();
        Outfit outfit = outfitMapper.selectById(outfitId);
        if (outfit == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "套装不存在");
        }
        if (outfit.getUserId() == null || outfit.getUserId() != userId) {
            throw new BizException(ErrorCode.BAD_REQUEST, "只能删除自己的套装");
        }
        outfitMapper.deleteById(outfitId);
    }

    private Map<Long, Clothing> loadClothing(List<Long> itemIds) {
        if (itemIds == null || itemIds.isEmpty()) {
            return Map.of();
        }
        long userId = UserContext.requireUserId();
        return clothingMapper.selectList(new LambdaQueryWrapper<Clothing>()
                        .eq(Clothing::getUserId, userId)
                        .in(Clothing::getId, itemIds))
                .stream()
                .collect(Collectors.toMap(Clothing::getId, item -> item, (a, b) -> a));
    }

    private OutfitVO toVO(Outfit outfit, Map<Long, Clothing> clothingById) {
        List<Long> itemIds = JsonUtils.parseLongList(outfit.getItemIds());
        List<String> itemNames = new ArrayList<>();
        for (Long id : itemIds) {
            Clothing item = clothingById.get(id);
            itemNames.add(item == null ? "已移除单品" : item.getName());
        }
        return new OutfitVO(
                outfit.getId(),
                outfit.getName(),
                outfit.getCoverUrl(),
                outfit.getOccasion(),
                outfit.getSeason(),
                itemIds,
                itemNames,
                outfit.getScore(),
                outfit.getAiGenerated(),
                outfit.getAiReason(),
                outfit.getCreatedAt());
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
