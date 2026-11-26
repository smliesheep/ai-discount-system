package com.discount.ai.service.promotion.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.discount.ai.common.exception.BizException;
import com.discount.ai.common.result.ResultCode;
import com.discount.ai.common.util.AmountUtils;
import com.discount.ai.common.util.JsonUtils;
import com.discount.ai.dao.mapper.CouponTemplateMapper;
import com.discount.ai.dao.mapper.ProductCategoryMapper;
import com.discount.ai.dao.mapper.PromotionRuleMapper;
import com.discount.ai.dao.mapper.UserCouponMapper;
import com.discount.ai.model.dto.promo.CouponCandidate;
import com.discount.ai.model.dto.promo.PromotionCalcItem;
import com.discount.ai.model.dto.promo.PromotionCalcResult;
import com.discount.ai.model.entity.CouponTemplate;
import com.discount.ai.model.entity.PromotionRule;
import com.discount.ai.model.entity.UserCoupon;
import com.discount.ai.service.promotion.PromotionCalculator;
import com.discount.ai.service.promotion.PromotionService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 优惠服务实现。
 *
 * <p><b>职责</b>：读取有效优惠规则、把规则/用户券转成计算候选、
 * 调用纯函数 {@link PromotionCalculator} 算最优方案、维护规则、描述适用范围。
 *
 * <p>本类只做"取数据 + 组装 + 落库"，不重复实现金额算法。
 * 显式指定 ruleId 计算时，会把该规则的 threshold 归零，使其绕开门槛过滤
 * （调用方明确指定了这张券，就按指定用）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PromotionServiceImpl implements PromotionService {

    /** 规则启用状态 */
    private static final int RULE_ENABLED = 1;
    /** 未使用券 */
    private static final int COUPON_UNUSED = 0;

    private final PromotionRuleMapper promotionRuleMapper;
    private final UserCouponMapper userCouponMapper;
    private final CouponTemplateMapper couponTemplateMapper;
    private final ProductCategoryMapper productCategoryMapper;

    @Override
    public List<PromotionRule> listEffective() {
        LocalDateTime now = LocalDateTime.now();
        return promotionRuleMapper.selectList(new LambdaQueryWrapper<PromotionRule>()
                .eq(PromotionRule::getStatus, RULE_ENABLED)
                .ge(PromotionRule::getEffectiveTo, now)
                .orderByAsc(PromotionRule::getPriority)
                .orderByAsc(PromotionRule::getId));
    }

    @Override
    public List<CouponCandidate> toCandidates(List<PromotionRule> rules) {
        if (rules == null || rules.isEmpty()) {
            return List.of();
        }
        return rules.stream()
                .filter(Objects::nonNull)
                .map(PromotionServiceImpl::toCandidate)
                .toList();
    }

    @Override
    public PromotionCalcResult calculate(List<PromotionCalcItem> items, List<Long> ruleIds) {
        boolean explicit = ruleIds != null && !ruleIds.isEmpty();
        List<PromotionRule> rules = explicit ? loadRulesByIds(ruleIds) : listEffective();
        if (rules.isEmpty()) {
            log.warn("优惠计算无可用规则 ruleIds={}", ruleIds);
            return PromotionCalculator.best(items, List.of());
        }
        List<CouponCandidate> candidates = explicit
                // 指定规则 = 用户主动选择该券，门槛不再拦截
                ? rules.stream().map(r -> toCandidate(withZeroThreshold(r))).toList()
                : toCandidates(rules);
        PromotionCalcResult result = PromotionCalculator.best(items, candidates);
        log.debug("优惠计算完成 rules={} bestPlan={} final={}", rules.size(),
                result.getBestPlan(), result.getFinalAmount());
        return result;
    }

    @Override
    public List<CouponCandidate> candidatesOfUser(Long userId) {
        if (userId == null) {
            return List.of();
        }
        LocalDateTime now = LocalDateTime.now();
        List<UserCoupon> coupons = userCouponMapper.selectList(new LambdaQueryWrapper<UserCoupon>()
                .eq(UserCoupon::getUserId, userId)
                .eq(UserCoupon::getStatus, COUPON_UNUSED)
                .gt(UserCoupon::getExpireAt, now)
                .orderByAsc(UserCoupon::getExpireAt));
        if (coupons.isEmpty()) {
            return List.of();
        }
        Set<Long> templateIds = coupons.stream()
                .map(UserCoupon::getTemplateId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (templateIds.isEmpty()) {
            return List.of();
        }
        Map<Long, CouponTemplate> templateMap = new HashMap<>();
        couponTemplateMapper.selectBatchIds(templateIds).forEach(t -> templateMap.put(t.getId(), t));

        Set<Long> promotionIds = templateMap.values().stream()
                .map(CouponTemplate::getPromotionId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (promotionIds.isEmpty()) {
            return List.of();
        }
        Map<Long, PromotionRule> ruleMap = new HashMap<>();
        promotionRuleMapper.selectBatchIds(promotionIds).stream()
                // 已停用 / 已过期的规则对应券不再作为候选，避免算出无法兑现的优惠
                .filter(r -> r.getStatus() != null && r.getStatus() == RULE_ENABLED)
                .filter(r -> r.getEffectiveTo() == null || !r.getEffectiveTo().isBefore(now))
                .forEach(r -> ruleMap.put(r.getId(), r));

        List<CouponCandidate> result = new ArrayList<>();
        for (Long promotionId : promotionIds) {
            PromotionRule rule = ruleMap.get(promotionId);
            if (rule != null) {
                result.add(toCandidate(rule));
            }
        }
        log.debug("用户可用券候选 userId={} coupons={} candidates={}", userId, coupons.size(), result.size());
        return result;
    }

    @Override
    public Long createRule(PromotionRule rule) {
        if (rule == null) {
            throw new BizException(ResultCode.PARAM_INVALID, "优惠规则不能为空");
        }
        if (rule.getName() == null || rule.getName().isBlank()) {
            throw new BizException(ResultCode.PARAM_INVALID, "规则名称不能为空");
        }
        if (rule.getType() == null || rule.getType().isBlank()) {
            throw new BizException(ResultCode.PARAM_INVALID, "规则类型不能为空");
        }
        rule.setId(null);
        applyDefaults(rule);
        promotionRuleMapper.insert(rule);
        log.info("新增优惠规则 id={} name={} type={}", rule.getId(), rule.getName(), rule.getType());
        return rule.getId();
    }

    @Override
    public void updateRule(PromotionRule rule) {
        if (rule == null || rule.getId() == null) {
            throw new BizException(ResultCode.PARAM_INVALID, "规则 id 不能为空");
        }
        if (promotionRuleMapper.selectById(rule.getId()) == null) {
            throw BizException.notFound();
        }
        applyDefaults(rule);
        promotionRuleMapper.updateById(rule);
        log.info("更新优惠规则 id={}", rule.getId());
    }

    @Override
    public String describeScope(PromotionRule rule) {
        if (rule == null || rule.getScopeJson() == null || rule.getScopeJson().isBlank()) {
            return "全场通用";
        }
        List<Long> categoryIds = parseCategoryIds(rule.getScopeJson());
        if (categoryIds.isEmpty()) {
            return "全场通用";
        }
        Map<Long, String> nameMap = new HashMap<>();
        productCategoryMapper.selectBatchIds(categoryIds).forEach(c -> nameMap.put(c.getId(), c.getName()));
        List<String> names = new ArrayList<>();
        for (Long id : categoryIds) {
            String name = nameMap.get(id);
            names.add(name == null ? ("类目#" + id) : name);
        }
        return String.join("、", names) + "专区";
    }

    // ------------------------------------------------------------------
    // 内部工具
    // ------------------------------------------------------------------

    /** 按 id 批量取规则（保持入参顺序，忽略不存在的 id） */
    private List<PromotionRule> loadRulesByIds(List<Long> ruleIds) {
        List<Long> ids = ruleIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return List.of();
        }
        Map<Long, PromotionRule> map = new LinkedHashMap<>();
        promotionRuleMapper.selectBatchIds(ids).forEach(r -> map.put(r.getId(), r));
        List<PromotionRule> ordered = new ArrayList<>();
        for (Long id : ids) {
            PromotionRule rule = map.get(id);
            if (rule != null) {
                ordered.add(rule);
            }
        }
        return ordered;
    }

    /** 规则 → 计算候选（字段语义与 promotion_rule 对齐） */
    private static CouponCandidate toCandidate(PromotionRule rule) {
        Integer stackable = rule.getStackable();
        return CouponCandidate.builder()
                .id(rule.getId())
                .name(displayName(rule))
                .type(rule.getType())
                .threshold(AmountUtils.scale(rule.getThreshold()))
                .value(rule.getDiscountValue())
                .stackable(stackable != null && stackable == 1)
                .priority(rule.getPriority() == null ? 0 : rule.getPriority())
                .build();
    }

    /** 指定规则参与计算时不受门槛限制：复制一份并把门槛归零 */
    private static PromotionRule withZeroThreshold(PromotionRule rule) {
        PromotionRule copy = new PromotionRule();
        copy.setId(rule.getId());
        copy.setName(rule.getName());
        copy.setType(rule.getType());
        copy.setThreshold(BigDecimal.ZERO);
        copy.setDiscountValue(rule.getDiscountValue());
        copy.setStackable(rule.getStackable());
        copy.setPriority(rule.getPriority());
        copy.setScopeJson(rule.getScopeJson());
        return copy;
    }

    /** 券名：优先用规则自身名称，缺失时按类型与面额推导 */
    private static String displayName(PromotionRule rule) {
        if (rule.getName() != null && !rule.getName().isBlank()) {
            return rule.getName();
        }
        String type = rule.getType() == null ? "" : rule.getType().toUpperCase();
        BigDecimal value = AmountUtils.scale(rule.getDiscountValue());
        BigDecimal threshold = AmountUtils.scale(rule.getThreshold());
        return switch (type) {
            case "DISCOUNT" -> rateLabel(value) + "折券";
            case "NEW_USER" -> "新客立减 " + AmountUtils.format(value) + " 元";
            case "CASH" -> "立减 " + AmountUtils.format(value) + " 元";
            default -> "满 " + AmountUtils.format(threshold) + " 减 " + AmountUtils.format(value);
        };
    }

    /** 把 0.80 渲染成 "8"，0.85 渲染成 "8.5" */
    private static String rateLabel(BigDecimal rate) {
        return AmountUtils.scale(rate).multiply(BigDecimal.TEN)
                .setScale(2, RoundingMode.HALF_UP)
                .stripTrailingZeros()
                .toPlainString();
    }

    /** 解析 scope_json 中的 categoryIds，容忍数组/单值/字符串数字 */
    private static List<Long> parseCategoryIds(String scopeJson) {
        Map<String, Object> map = JsonUtils.toMap(scopeJson);
        if (map == null || map.isEmpty()) {
            return List.of();
        }
        Object raw = map.get("categoryIds");
        if (raw == null) {
            return List.of();
        }
        List<Long> ids = new ArrayList<>();
        if (raw instanceof Iterable<?> iterable) {
            for (Object o : iterable) {
                Long id = toLong(o);
                if (id != null) {
                    ids.add(id);
                }
            }
        } else {
            Long id = toLong(raw);
            if (id != null) {
                ids.add(id);
            }
        }
        return ids;
    }

    private static Long toLong(Object o) {
        if (o == null) {
            return null;
        }
        if (o instanceof Number n) {
            return n.longValue();
        }
        try {
            return Long.parseLong(o.toString().trim());
        } catch (NumberFormatException e) {
            // 脏数据：忽略该 id，不阻断整个范围描述
            return null;
        }
    }

    /** 落库前的默认值补全 */
    private static void applyDefaults(PromotionRule rule) {
        if (rule.getThreshold() == null) {
            rule.setThreshold(BigDecimal.ZERO);
        }
        if (rule.getDiscountValue() == null) {
            rule.setDiscountValue(BigDecimal.ZERO);
        }
        if (rule.getStackable() == null) {
            rule.setStackable(0);
        }
        if (rule.getPriority() == null) {
            rule.setPriority(0);
        }
        if (rule.getStatus() == null) {
            rule.setStatus(RULE_ENABLED);
        }
    }
}
