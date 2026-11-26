package com.discount.ai.service.promotion;

import com.discount.ai.model.dto.promo.CouponCandidate;
import com.discount.ai.model.dto.promo.PromotionCalcItem;
import com.discount.ai.model.dto.promo.PromotionCalcResult;
import com.discount.ai.model.entity.PromotionRule;

import java.math.BigDecimal;
import java.util.List;

/**
 * 优惠服务：规则读取 + 最优优惠计算。
 *
 * <p>纯计算逻辑在 {@code PromotionCalculator}（无 Spring 依赖，可单测）；
 * 本接口负责"取数据 + 调计算 + 落库规则"。
 */
public interface PromotionService {

    /** 当前有效（未过期、启用）的优惠规则 */
    List<PromotionRule> listEffective();

    /** 转为计算用的候选券模型 */
    List<CouponCandidate> toCandidates(List<PromotionRule> rules);

    /**
     * 计算最优优惠方案。
     *
     * @param items   待计算条目（名称 + 金额）
     * @param ruleIds 指定参与计算的规则 id；为空表示使用全部有效规则
     */
    PromotionCalcResult calculate(List<PromotionCalcItem> items, List<Long> ruleIds);

    /** 指定用户的可用券（未使用且未过期）对应的候选券 */
    List<CouponCandidate> candidatesOfUser(Long userId);

    Long createRule(PromotionRule rule);

    void updateRule(PromotionRule rule);

    /** 供 ETL 组装正文：类目名拼接 */
    String describeScope(PromotionRule rule);
}
