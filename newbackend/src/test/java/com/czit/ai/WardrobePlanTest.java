package com.czit.ai;

import com.czit.common.BizException;
import com.czit.entity.Clothing;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class WardrobePlanTest {
    private static final LocalDate DAY = LocalDate.of(2026, 12, 25);

    private static Clothing item(long id, String category, String name) {
        Clothing item = new Clothing();
        item.setId(id);
        item.setUserId(1L);
        item.setCategory(category);
        item.setName(name);
        item.setWearCount(0);
        return item;
    }

    private static WardrobePlan plan(int temperature, String scene, String preference, Clothing... items) {
        return new WardrobePlan(List.of(items), new WardrobePlan.Context(DAY, temperature, "", scene,
                List.of("复古"), preference));
    }

    @Test void temperatureChangesTopAndLayering() {
        var knit = item(1, "TOP", "羊毛衫");
        knit.setSeason("AUTUMN,WINTER");
        var tee = item(2, "TOP", "短袖");
        tee.setSeason("SUMMER");
        var pants = item(3, "BOTTOM", "长裤");
        var coat = item(4, "OUTER", "大衣");
        assertEquals(List.of(knit, pants, coat), plan(3, "校园", "", tee, knit, pants, coat).today());
        assertEquals(List.of(tee, pants), plan(31, "校园", "", tee, knit, pants, coat).today());
    }

    @Test void profileOccasionAndRecentWearAffectChoice() {
        var shirt = item(1, "TOP", "通勤衬衫");
        var hoodie = item(2, "TOP", "休闲卫衣");
        hoodie.setStyleTags("[\"复古\"]");
        var pants = item(3, "BOTTOM", "直筒裤");
        assertSame(hoodie, plan(20, "校园", "", shirt, hoodie, pants).today().get(0));
        assertSame(shirt, plan(20, "答辩", "", shirt, hoodie, pants).today().get(0));
        shirt.setWearCount(4);
        shirt.setLastWornAt(DAY);
        assertSame(hoodie, plan(20, "答辩", "", shirt, hoodie, pants).today().get(0));
    }

    @Test void noImaginaryPiecesOrDressWithSeparates() {
        var pants = item(3, "BOTTOM", "长裤");
        var incomplete = plan(18, "日常", "", pants);
        assertTrue(incomplete.today().isEmpty());
        assertTrue(incomplete.missing().contains("上装"));
        var dress = item(4, "DRESS", "连衣裙");
        assertEquals(List.of(dress), plan(18, "日常", "", pants, dress).today());
    }

    @Test void oneSwapPreservesOrderAndLocksEvenIfModelChangesIds() {
        var black = item(1, "TOP", "黑色毛衣");
        var pants = item(2, "BOTTOM", "长裤");
        var dark = item(3, "TOP", "深色衬衫");
        dark.setColorHex("#222222");
        var otherPants = item(4, "BOTTOM", "短裤");
        var light = item(5, "TOP", "米色毛衣");
        light.setColorHex("#eeeedd");
        var plan = plan(20, "校园", "亮一点", black, pants, dark, otherPants, light);
        var options = plan.choices(List.of(1L, 2L), List.of(2L));
        assertEquals(List.of(light, dark), options.get("TOP"));
        assertEquals(List.of(pants), options.get("BOTTOM"));
        assertEquals(List.of(light, pants), WardrobeStylist.match(options, List.of(2, 5)));
        for (var ids : List.of(List.of(1, 2), List.of(5, 4), List.of(2, 2), List.of(5, 99),
                List.of(2), List.of(2, 3, 5), List.of("5", "2"))) {
            assertTrue(WardrobeStylist.match(options, ids).isEmpty());
        }
    }

    @Test void rejectsStaleUnknownDuplicateOrUnchangeableSets() {
        var plan = plan(20, "日常", "", item(1, "TOP", "上衣"), item(2, "BOTTOM", "长裤"));
        assertThrows(BizException.class, () -> plan.choices(List.of(1L, 2L), List.of(1L)));
        assertThrows(BizException.class, () -> plan.choices(List.of(1L, 2L), List.of(1L, 2L)));
        assertThrows(BizException.class, () -> plan.choices(List.of(1L, 2L), List.of(99L)));
        assertThrows(BizException.class, () -> plan.choices(List.of(1L, 1L), List.of()));
        assertThrows(BizException.class, () -> plan.choices(List.of(99L, 2L), List.of(99L)));
    }
}
