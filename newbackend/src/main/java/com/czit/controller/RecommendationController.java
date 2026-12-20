package com.czit.controller;

import com.czit.common.Result;
import com.czit.service.RecommendationService;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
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

    public RecommendationController(RecommendationService recommendationService) {
        this.recommendationService = recommendationService;
    }

    @PostMapping("/{id}/adopt")
    public Result adopt(@PathVariable long id, @RequestBody(required = false) AdoptRequest request) {
        recommendationService.adopt(id, request == null ? null : request.action(),
                request == null ? null : request.clothingId());
        return Result.ok();
    }
}
