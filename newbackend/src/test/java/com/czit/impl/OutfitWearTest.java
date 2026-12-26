package com.czit.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.czit.common.BizException;
import com.czit.common.UserContext;
import com.czit.entity.Clothing;
import com.czit.entity.Outfit;
import com.czit.entity.WearLog;
import com.czit.mapper.ClothingMapper;
import com.czit.mapper.OutfitMapper;
import com.czit.mapper.WearLogMapper;
import com.czit.service.OutfitService.SaveOutfitRequest;
import com.czit.service.RecommendationService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;

import static org.junit.jupiter.api.Assertions.*;

/** 覆盖业务层的写入次数和拒绝路径。SQL、事务隔离和双窗口并发由 MySQL 联调检查。 */
class OutfitWearTest {
    private final List<Outfit> outfits = new ArrayList<>();
    private final List<WearLog> logs = new ArrayList<>();
    private final List<Clothing> clothes = List.of(piece(1, "TOP"), piece(2, "BOTTOM"));
    private final SaveOutfitRequest request = new SaveOutfitRequest("校园搭配", List.of(1L, 2L), "校园",
            null, null, null, null);
    private OutfitServiceImpl service;

    @BeforeAll static void metadata() {
        for (var entity : List.of(Clothing.class, Outfit.class, WearLog.class)) {
            var assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "test");
            assistant.setCurrentNamespace(entity.getName());
            TableInfoHelper.initTableInfo(assistant, entity);
        }
    }

    @BeforeEach void setup() {
        UserContext.set(7L);
        var wardrobe = mapper(ClothingMapper.class, (method, arg) -> switch (method) {
            case "selectList" -> clothes;
            case "updateById" -> {
                Clothing patch = (Clothing) arg;
                Clothing row = clothes.stream().filter(c -> c.getId().equals(patch.getId())).findFirst().orElseThrow();
                row.setWearCount(patch.getWearCount());
                row.setLastWornAt(patch.getLastWornAt());
                yield 1;
            }
            default -> throw new AssertionError(method);
        });
        var saved = mapper(OutfitMapper.class, (method, arg) -> switch (method) {
            case "selectList" -> outfits;
            case "insert" -> {
                Outfit row = (Outfit) arg;
                row.setId(101L + outfits.size());
                outfits.add(row);
                yield 1;
            }
            default -> throw new AssertionError(method);
        });
        var history = mapper(WearLogMapper.class, (method, arg) -> switch (method) {
            case "selectCount" -> (long) logs.size();
            case "insert" -> {
                logs.add((WearLog) arg);
                yield 1;
            }
            default -> throw new AssertionError(method);
        });
        var recommendations = mapper(RecommendationService.class, (method, arg) -> {
            assertEquals("adoptSaved", method);
            return false;
        });
        service = new OutfitServiceImpl(saved, wardrobe, history, recommendations);
    }

    @AfterEach void clear() {
        UserContext.clear();
    }

    @Test void saveDoesNotWearAndRepeatedWearReusesTheSameLook() {
        var saved = service.create(request);
        assertTrue(logs.isEmpty());
        assertEquals(0, clothes.get(0).getWearCount().intValue());
        var worn = service.wear(request);
        assertEquals(saved.id(), worn.outfit().id());
        assertEquals(2, worn.updatedItems());
        assertFalse(worn.alreadyRecorded());
        assertTrue(service.wear(request).alreadyRecorded());
        assertEquals(1, outfits.size());
        assertEquals(1, logs.size());
        assertEquals(saved.id(), logs.get(0).getOutfitId());
        assertTrue(clothes.stream().allMatch(item -> item.getWearCount() == 1));
    }

    @Test void firstWearSavesAndDoesNotIncrementAlreadyWornPieces() {
        clothes.get(1).setWearCount(3);
        clothes.get(1).setLastWornAt(LocalDate.now(ZoneId.of("Asia/Shanghai")));
        assertEquals(1, service.wear(request).updatedItems());
        assertEquals(1, outfits.size());
        assertEquals(3, clothes.get(1).getWearCount().intValue());
        assertEquals("校园", logs.get(0).getOccasion());
    }

    @Test void foreignOrMissingItemCannotPartiallyUpdateTheLook() {
        clothes.get(1).setUserId(77L);
        assertThrows(BizException.class, () -> service.wear(request));
        assertTrue(outfits.isEmpty());
        assertTrue(logs.isEmpty());
        assertEquals(0, clothes.get(0).getWearCount().intValue());
    }

    private static Clothing piece(long id, String category) {
        Clothing row = new Clothing();
        row.setId(id);
        row.setUserId(7L);
        row.setCategory(category);
        row.setName(category);
        row.setWearCount(0);
        return row;
    }

    private static <T> T mapper(Class<T> type, BiFunction<String, Object, Object> calls) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (target, method, args) -> calls.apply(method.getName(), args[0])));
    }
}
