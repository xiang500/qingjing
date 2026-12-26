package com.czit.ai;

import com.czit.common.BizException;
import com.czit.common.ClothingCategory;
import com.czit.common.JsonUtils;
import com.czit.entity.Clothing;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 同一组排序规则用于首页、局部换装的候选筛选和离线选择。一次请求只看一个账号。 */
final class WardrobePlan {
    record Context(LocalDate date, int temperature, String condition, String occasion,
                   List<String> styles, String preference) {
        boolean needsOuter() {
            return !"居家".equals(occasion) && (temperature < 18 || temperature < 23 && wet());
        }

        boolean wet() {
            return condition.contains("雨") || condition.contains("雪");
        }
    }

    private final Context context;
    private final Map<Long, Clothing> byId = new HashMap<>();
    private final Map<String, List<Clothing>> groups = new HashMap<>();
    private final Map<Long, Integer> scores = new HashMap<>();

    WardrobePlan(List<Clothing> items, Context context) {
        this.context = context;
        for (Clothing item : items) {
            if (ClothingCategory.of(item.getCategory()).isEmpty()) continue;
            byId.put(item.getId(), item);
            scores.put(item.getId(), rank(item));
            groups.computeIfAbsent(item.getCategory(), key -> new ArrayList<>()).add(item);
        }
        // 同一日、同一衣橱可复现，只有同分时才按日期轮换。
        Comparator<Clothing> order = Comparator.<Clothing>comparingInt(item -> scores.get(item.getId()))
                .reversed().thenComparingLong(item -> tieBreak(item.getId())).thenComparing(Clothing::getId);
        groups.values().forEach(group -> group.sort(order));
    }

    private long tieBreak(long id) {
        return Math.floorMod((id + context.date().toEpochDay()) * 2_654_435_761L, 4_294_967_296L);
    }

    private int rank(Clothing item) {
        String description = String.join(" ", item.getName(), item.getSubCategory(), item.getMaterial(),
                item.getColor(), item.getStyleTags());
        int degrees = context.temperature();
        List<String> seasons = JsonUtils.splitCsv(item.getSeason());
        boolean fits = degrees <= 10 ? seasons.contains("WINTER") :
                degrees >= 26 ? seasons.contains("SUMMER") :
                seasons.contains("SPRING") || seasons.contains("AUTUMN");
        int score = seasons.isEmpty() ? 0 : fits ? 24 : -18;
        if (contains(description, "羽绒", "羊毛", "厚款", "加绒", "毛呢", "保暖")) {
            score += degrees <= 12 ? 20 : degrees >= 22 ? -40 : 0;
        }
        if (contains(description, "短袖", "吊带", "无袖", "背心", "短裤", "凉鞋")) {
            score += degrees >= 25 ? 14 : degrees < 15 ? -32 : 0;
        }
        if (context.wet()) {
            if (contains(description, "防水", "防雨", "冲锋衣")) score += 24;
            if (contains(description, "麂皮", "绒面", "拖地", "白鞋")) score -= 20;
        }
        String scene = context.occasion();
        if (description.contains(scene)) score += 22;
        if (contains(scene, "答辩", "通勤", "面试") || contains(context.preference(), "正式", "见老师", "面试")) {
            if (contains(description, "西装", "通勤", "衬衫", "西裤", "正装", "简约", "乐福")) score += 24;
            if (contains(description, "破洞", "运动", "印花", "居家")) score -= 16;
        } else if (contains(scene, "上课", "校园", "日常") && contains(description, "休闲", "学院", "牛仔", "舒适")) {
            score += 12;
        } else if (contains(scene, "约会", "聚会") && contains(description, "温柔", "浪漫", "法式", "精致")) {
            score += 12;
        }
        if (matchesStyle(description)) score += 15;
        if (Boolean.TRUE.equals(item.getFavorite())) score += 5;
        score -= Math.min(9, wears(item));
        LocalDate worn = item.getLastWornAt();
        if (worn == null) score += 10;
        else {
            long days = ChronoUnit.DAYS.between(worn, context.date());
            score += days < 1 ? -55 : days == 1 ? -38 : days <= 3 ? -14 : days >= 30 ? 8 : 0;
        }
        String preference = context.preference();
        if (contains(preference, "亮", "浅色", "浅一点", "深色", "暗一点", "深一点")) {
            boolean brighter = contains(preference, "亮", "浅色", "浅一点");
            int light = brightness(item);
            score += (brighter ? 1 : -1) * (light - 128) / 2;
        }
        for (String word : List.of("休闲", "宽松", "简约", "运动", "保暖", "轻薄", "透气", "防水", "复古", "衬衫", "牛仔")) {
            if (preference.contains(word) && description.contains(word)) score += 26;
        }
        for (String color : List.of("黑", "白", "灰", "蓝", "红", "绿", "粉", "紫", "黄", "棕", "橙")) {
            if (preference.contains(color + "色") && description.contains(color)) {
                score += contains(preference, "不要" + color, "避开" + color, "不想穿" + color) ? -80 : 65;
            }
        }
        return score;
    }

    private boolean matchesStyle(String description) {
        return context.styles().stream().anyMatch(style -> style != null && !style.isBlank() && description.contains(style));
    }

    private static int brightness(Clothing item) {
        String hex = item.getColorHex();
        if (hex == null || !hex.matches("#[0-9a-fA-F]{6}")) {
            String color = String.valueOf(item.getColor());
            return contains(color, "白", "浅", "亮") ? 222 : contains(color, "黑", "深", "暗") ? 40 : 128;
        }
        int rgb = Integer.parseInt(hex.substring(1), 16);
        return (299 * (rgb >> 16) + 587 * (rgb >> 8 & 255) + 114 * (rgb & 255)) / 1000;
    }

    private static boolean contains(String text, String... words) {
        for (String word : words) if (text.contains(word)) return true;
        return false;
    }

    private static int wears(Clothing item) {
        return item.getWearCount() == null ? 0 : Math.max(0, item.getWearCount());
    }

    private Clothing first(String category) {
        var group = groups.get(category);
        return group == null ? null : group.get(0);
    }

    List<Clothing> today() {
        List<Clothing> result = new ArrayList<>();
        Clothing dress = first("DRESS"), top = first("TOP"), bottom = first("BOTTOM");
        if (dress != null && (top == null || bottom == null ||
                2 * scores.get(dress.getId()) > scores.get(top.getId()) + scores.get(bottom.getId()))) {
            result.add(dress);
        } else if (top != null && bottom != null) {
            result.add(top);
            result.add(bottom);
        } else return List.of();
        if (context.needsOuter() && first("OUTER") != null) result.add(first("OUTER"));
        if (!"居家".equals(context.occasion())) {
            if (first("SHOES") != null) result.add(first("SHOES"));
            if (first("BAG") != null && !"运动".equals(context.occasion())) result.add(first("BAG"));
        }
        return result;
    }

    String missing() {
        if (byId.isEmpty()) return "先录入上装和下装，或一件连衣裙，就能搭出第一套。";
        if (first("TOP") == null && first("BOTTOM") == null) return "还缺上装和下装，也可以录入一件连衣裙。";
        return first("TOP") == null ? "再加一件上装，就能和现有下装搭配。" : "再加一件下装，就能和现有上装搭配。";
    }

    String reason(List<Clothing> chosen) {
        List<String> reasons = new ArrayList<>();
        if (context.needsOuter()) {
            reasons.add(chosen.stream().anyMatch(item -> "OUTER".equals(item.getCategory()))
                    ? "出门多带一层，方便随时增减" : "这套没有外套，出门记得另外添衣");
        } else if (context.temperature() >= 26) reasons.add("天气偏热，减少叠穿");
        if (context.wet()) reasons.add("有" + context.condition() + "，记得带伞");
        chosen.stream().filter(item -> matchesStyle(String.valueOf(item.getStyleTags())))
                .findFirst().ifPresent(item -> reasons.add("「" + item.getName() + "」符合你的风格偏好"));
        chosen.stream().filter(item -> wears(item) == 0 || item.getLastWornAt() != null)
                .min(Comparator.comparing(Clothing::getLastWornAt, Comparator.nullsFirst(Comparator.naturalOrder())))
                .ifPresent(item -> {
                    if (wears(item) == 0) reasons.add("「" + item.getName() + "」还没有穿着记录");
                    else {
                        long days = ChronoUnit.DAYS.between(item.getLastWornAt(), context.date());
                        if (days >= 7) reasons.add("「" + item.getName() + "」上次穿是 " + days + " 天前");
                    }
                });
        return reasons.isEmpty() ? "按今天的气温和" + context.occasion() + "场合选取，优先考虑最近少穿的单品。"
                : String.join("，", reasons) + "。";
    }

    /** 锁定组只能取原 ID，待换组只能取同类的其他 ID。保留原来每件衣物的位置。 */
    Map<String, List<Clothing>> choices(List<Long> ids, List<Long> locked) {
        if (ids == null || ids.isEmpty() || ids.size() > ClothingCategory.values().length ||
                ids.stream().anyMatch(id -> id == null || id <= 0) || new HashSet<>(ids).size() != ids.size() ||
                locked == null || locked.size() >= ids.size() || locked.stream().anyMatch(java.util.Objects::isNull) ||
                !ids.containsAll(locked) ||
                new HashSet<>(locked).size() != locked.size()) throw new BizException("请选好要保留的单品，并留出至少一件可替换的衣物");
        Set<Long> fixed = Set.copyOf(locked);
        Map<String, List<Clothing>> choices = new LinkedHashMap<>();
        for (long id : ids) {
            Clothing original = byId.get(id);
            if (original == null) throw new BizException("原搭配中有单品已不可用，请重新选择搭配");
            String type = original.getCategory();
            if (choices.containsKey(type)) throw new BizException("同类单品只能选一件");
            List<Clothing> options = fixed.contains(id) ? List.of(original) : groups.get(type).stream()
                    .filter(item -> item.getId() != id).limit(5).toList();
            if (options.isEmpty()) throw new BizException("衣橱里没有其他" + ClothingCategory.labelOf(type)
                    + "，原搭配已保留。可以锁定这件，改换其他单品。");
            choices.put(type, options);
        }
        boolean dress = choices.containsKey("DRESS");
        boolean top = choices.containsKey("TOP"), bottom = choices.containsKey("BOTTOM");
        if (dress ? top || bottom : !top || !bottom) throw new BizException("请从一套完整搭配发起调整");
        return choices;
    }
}
