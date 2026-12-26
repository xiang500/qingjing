package com.czit.controller;

import com.czit.ai.WardrobeStylist;
import com.czit.common.Result;
import com.czit.common.UserContext;
import com.czit.service.RecommendationService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 分别记录查看、试穿和保存。查看造型本身不计入采纳率。
 */
@RestController
@RequestMapping("/api/recommendations")
public class RecommendationController {

    public record AdoptRequest(String action, Long clothingId) {
    }

    private final RecommendationService recommendationService;
    private final WardrobeStylist stylist;

    public RecommendationController(RecommendationService recommendationService, WardrobeStylist stylist) {
        this.recommendationService = recommendationService;
        this.stylist = stylist;
    }

    @GetMapping("/today")
    public Result today(@RequestParam(defaultValue = "上海") String city,
                        @RequestParam(defaultValue = "日常") String occasion) {
        return Result.ok(stylist.today(UserContext.requireUserId(), city, occasion));
    }

    @PostMapping("/{id}/adopt")
    public Result adopt(@PathVariable long id, @RequestBody(required = false) AdoptRequest request) {
        recommendationService.adopt(id, request == null ? null : request.action(),
                request == null ? null : request.clothingId());
        return Result.ok();
    }
}
