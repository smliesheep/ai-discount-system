package com.discount.ai.web.controller;

import cn.dev33.satoken.stp.StpUtil;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.discount.ai.common.result.PageResult;
import com.discount.ai.common.result.Result;
import com.discount.ai.dao.mapper.PromotionRuleMapper;
import com.discount.ai.dao.util.PageUtils;
import com.discount.ai.model.dto.promo.PromotionCalcItem;
import com.discount.ai.model.dto.promo.PromotionCalcResult;
import com.discount.ai.model.dto.web.ShopDtos;
import com.discount.ai.model.entity.PromotionRule;
import com.discount.ai.service.promotion.PromotionService;
import com.discount.ai.web.annotation.RequirePermission;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 优惠规则与优惠计算接口。
 *
 * <p>规则列表只读查询走 {@link PromotionRuleMapper} 分页（{@code PromotionService} 只提供
 * {@code listEffective()} 全量查询，用它做分页会把整表读进内存）；
 * 优惠计算走 {@link PromotionService#calculate}，确保页面与 AI 工具用同一套算法。
 */
@Slf4j
@RestController
@RequiredArgsConstructor
public class PromotionController {

    /** 单页上限 */
    private static final long MAX_PAGE_SIZE = 100L;

    private final PromotionService promotionService;
    private final PromotionRuleMapper promotionRuleMapper;

    /** 优惠规则分页（公开只读） */
    @GetMapping("/api/promotion/rules")
    public Result<PageResult<PromotionRule>> rules(
            @RequestParam(defaultValue = "1") long pageNum,
            @RequestParam(defaultValue = "10") long pageSize) {

        long safePageNum = Math.max(pageNum, 1L);
        long safePageSize = Math.min(Math.max(pageSize, 1L), MAX_PAGE_SIZE);
        Page<PromotionRule> page = new Page<>(safePageNum, safePageSize);
        Page<PromotionRule> result = promotionRuleMapper.selectPage(page,
                new LambdaQueryWrapper<PromotionRule>()
                        .orderByAsc(PromotionRule::getPriority)
                        .orderByAsc(PromotionRule::getId));
        return Result.ok(PageUtils.toResult(result));
    }

    /**
     * 最优优惠计算（公开）。
     *
     * <p>{@code ruleIds} 为空表示用全部有效规则；{@code items} 为「条目名 + 金额」。
     */
    @PostMapping("/api/coupon/calc")
    public Result<PromotionCalcResult> calc(@Valid @RequestBody ShopDtos.CalcReq req) {
        List<PromotionCalcItem> items = req.items().stream()
                .map(i -> new PromotionCalcItem(i.name(), i.amount()))
                .toList();
        List<Long> ruleIds = req.ruleIds() == null || req.ruleIds().isEmpty() ? null : req.ruleIds();
        return Result.ok(promotionService.calculate(items, ruleIds));
    }

    /** 新建优惠规则（管理端，需 promotion:write） */
    @PostMapping("/api/admin/promotion")
    @RequirePermission("promotion:write")
    public Result<Long> createRule(@Valid @RequestBody ShopDtos.PromotionRuleReq req) {
        PromotionRule rule = toEntity(req, null);
        rule.setCreatedBy(StpUtil.getLoginIdAsLong());
        Long id = promotionService.createRule(rule);
        log.info("优惠规则创建 id={} name={} by={}", id, rule.getName(), rule.getCreatedBy());
        return Result.ok(id);
    }

    /** 修改优惠规则（管理端，需 promotion:write） */
    @PutMapping("/api/admin/promotion/{id}")
    @RequirePermission("promotion:write")
    public Result<Void> updateRule(@PathVariable Long id, @Valid @RequestBody ShopDtos.PromotionRuleReq req) {
        PromotionRule rule = toEntity(req, id);
        promotionService.updateRule(rule);
        log.info("优惠规则更新 id={} name={} by={}", id, rule.getName(), StpUtil.getLoginIdAsLong());
        return Result.ok();
    }

    // ------------------------------------------------------------------
    // 内部方法
    // ------------------------------------------------------------------

    /** 请求体 → 实体；{@code id} 为 null 表示新建 */
    private PromotionRule toEntity(ShopDtos.PromotionRuleReq req, Long id) {
        PromotionRule rule = new PromotionRule();
        rule.setId(id);
        rule.setName(req.name().trim());
        rule.setType(req.type().trim().toUpperCase());
        rule.setThreshold(req.threshold());
        rule.setDiscountValue(req.discountValue());
        rule.setStackable(req.stackable());
        rule.setPriority(req.priority());
        rule.setScopeJson(req.scopeJson());
        // 生效期必须显式传递：promotion_rule.effective_from/effective_to 是 NOT NULL 且无默认值，
        // 漏掉会让 INSERT 报 "Field 'effective_from' doesn't have a default value"（HTTP 500），
        // 表现为"管理端新建优惠"完全不可用。
        rule.setEffectiveFrom(req.effectiveFrom());
        rule.setEffectiveTo(req.effectiveTo());
        rule.setStatus(req.status());
        return rule;
    }
}
