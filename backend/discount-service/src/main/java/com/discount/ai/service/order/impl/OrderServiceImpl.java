package com.discount.ai.service.order.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.discount.ai.common.exception.BizException;
import com.discount.ai.common.result.PageResult;
import com.discount.ai.common.result.ResultCode;
import com.discount.ai.common.util.AmountUtils;
import com.discount.ai.common.util.DateUtils;
import com.discount.ai.common.util.JsonUtils;
import com.discount.ai.common.util.MaskUtils;
import com.discount.ai.dao.mapper.CartItemMapper;
import com.discount.ai.dao.mapper.CouponTemplateMapper;
import com.discount.ai.dao.mapper.OrderItemMapper;
import com.discount.ai.dao.mapper.OrderMainMapper;
import com.discount.ai.dao.mapper.ProductMapper;
import com.discount.ai.dao.mapper.UserCouponMapper;
import com.discount.ai.dao.util.PageUtils;
import com.discount.ai.model.dto.order.OrderQueryResult;
import com.discount.ai.model.dto.promo.PromotionCalcItem;
import com.discount.ai.model.dto.promo.PromotionCalcResult;
import com.discount.ai.model.entity.CartItem;
import com.discount.ai.model.entity.CouponTemplate;
import com.discount.ai.model.entity.OrderItem;
import com.discount.ai.model.entity.OrderMain;
import com.discount.ai.model.entity.Product;
import com.discount.ai.model.entity.UserCoupon;
import com.discount.ai.service.cart.CartService;
import com.discount.ai.service.coupon.CouponService;
import com.discount.ai.service.order.OrderService;
import com.discount.ai.service.promotion.PromotionService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;

/**
 * 订单服务实现。
 *
 * <p><b>职责</b>：
 * <ol>
 *   <li>下单：以数据库中的商品价格<b>重新计算</b>金额与优惠（不信任任何前端金额），
 *       落订单主表 + 明细快照 + 乐观扣库存 + 核销券 + 清购物车，全过程一个事务；</li>
 *   <li>查询：{@link #page}、{@link #getByOrderNoOrThrow}、{@link #cancel}、{@link #queryOwn}
 *       全部以 {@code user_id} 作为 SQL 条件强制过滤，他人订单抛 {@link ResultCode#FORBIDDEN}，
 *       从数据访问层杜绝水平越权（见《开发设计文档》7.5.7）；</li>
 *   <li>取消：仅 {@code PENDING} 可取消，回滚库存与券状态。</li>
 * </ol>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OrderServiceImpl implements OrderService {

    /** 订单状态：待支付 */
    private static final String STATUS_PENDING = "PENDING";
    /** 订单状态：已取消 */
    private static final String STATUS_CANCELLED = "CANCELLED";

    /** 单号时间戳部分 */
    private static final DateTimeFormatter ORDER_NO_TIME = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    /** queryOwn 默认/最大返回条数 */
    private static final int DEFAULT_QUERY_LIMIT = 5;
    private static final int MAX_QUERY_LIMIT = 50;

    /** 单页最大条数（与 MyBatis-Plus 分页插件 maxLimit 保持一致） */
    private static final long MAX_PAGE_SIZE = 100L;

    private final CartItemMapper cartItemMapper;
    private final ProductMapper productMapper;
    private final OrderMainMapper orderMainMapper;
    private final OrderItemMapper orderItemMapper;
    private final UserCouponMapper userCouponMapper;
    private final CouponTemplateMapper couponTemplateMapper;

    private final PromotionService promotionService;
    private final CouponService couponService;
    private final CartService cartService;

    /** 下单行：购物车项 + 商品 + 库内单价与行金额快照 */
    private record OrderLine(CartItem cartItem, Product product, BigDecimal price, BigDecimal amount) {
    }

    // ------------------------------------------------------------------
    // 下单
    // ------------------------------------------------------------------

    @Override
    @Transactional(rollbackFor = Exception.class)
    public OrderMain submit(Long userId, List<Long> cartItemIds, List<Long> userCouponIds) {
        Long uid = requireUser(userId);

        // 1. 购物车项：去重后必须全部存在且属于当前用户
        List<Long> cartIds = distinctIds(cartItemIds);
        if (cartIds.isEmpty()) {
            throw new BizException(ResultCode.PARAM_INVALID, "请先选择要结算的购物车商品");
        }
        Map<Long, CartItem> cartMap = cartItemMapper.selectBatchIds(cartIds).stream()
                .collect(Collectors.toMap(CartItem::getId, c -> c, (a, b) -> a, LinkedHashMap::new));
        if (cartMap.size() != cartIds.size()) {
            throw new BizException(ResultCode.PARAM_INVALID, "购物车中有商品已不存在，请刷新后重试");
        }
        for (Long cartId : cartIds) {
            CartItem item = cartMap.get(cartId);
            // 越权点 1：只能结算自己的购物车
            if (!Objects.equals(item.getUserId(), uid)) {
                log.warn("下单越权拦截 userId={} cartItemId={} owner={}", uid, cartId, item.getUserId());
                throw BizException.forbidden();
            }
        }

        // 2. 商品快照校验（上架 + 库存），并逐行用库内价格重算金额
        Set<Long> productIds = cartMap.values().stream()
                .map(CartItem::getProductId).filter(Objects::nonNull).collect(Collectors.toCollection(LinkedHashSet::new));
        Map<Long, Product> productMap = productIds.isEmpty() ? Map.of()
                : productMapper.selectBatchIds(productIds).stream()
                .collect(Collectors.toMap(Product::getId, p -> p, (a, b) -> a));

        List<OrderLine> lines = new ArrayList<>(cartIds.size());
        List<PromotionCalcItem> calcItems = new ArrayList<>(cartIds.size());
        BigDecimal totalAmount = BigDecimal.ZERO;
        for (Long cartId : cartIds) {
            CartItem cartItem = cartMap.get(cartId);
            Product product = cartItem.getProductId() == null ? null : productMap.get(cartItem.getProductId());
            if (product == null) {
                throw new BizException(ResultCode.NOT_FOUND, "商品不存在或已删除");
            }
            if (product.getStatus() == null || product.getStatus() != 1) {
                throw new BizException(ResultCode.PARAM_INVALID, "商品「" + product.getTitle() + "」已下架");
            }
            int quantity = cartItem.getQuantity() == null ? 0 : cartItem.getQuantity();
            if (quantity <= 0) {
                throw new BizException(ResultCode.PARAM_INVALID, "商品「" + product.getTitle() + "」购买数量不合法");
            }
            if (product.getStock() == null || product.getStock() < quantity) {
                throw new BizException(ResultCode.STOCK_NOT_ENOUGH, "商品「" + product.getTitle() + "」库存不足");
            }
            // 金额一律取库内价格，忽略任何前端传入的金额
            BigDecimal price = AmountUtils.scale(product.getPrice());
            BigDecimal amount = AmountUtils.scale(price.multiply(BigDecimal.valueOf(quantity)));
            totalAmount = totalAmount.add(amount);
            lines.add(new OrderLine(cartItem, product, price, amount));
            calcItems.add(new PromotionCalcItem(product.getTitle(), amount));
        }
        totalAmount = AmountUtils.scale(totalAmount);
        if (totalAmount.signum() <= 0) {
            throw new BizException(ResultCode.PARAM_INVALID, "订单金额不合法");
        }

        // 3. 券 → 优惠规则：user_coupon → coupon_template.promotion_id
        List<Long> couponIds = distinctIds(userCouponIds);
        List<Long> ruleIds = resolveRuleIds(uid, couponIds);
        if (!couponIds.isEmpty()) {
            // 归属 + 可用性校验（券不属于本人 / 已使用 / 已过期都会在这里被拒绝）
            couponService.validateOwnership(uid, couponIds);
        }

        // 4. 重新计算优惠（ruleIds 为空时按 PromotionService 契约使用全部有效规则）
        PromotionCalcResult calc = promotionService.calculate(calcItems, ruleIds);
        BigDecimal discountAmount;
        BigDecimal payAmount;
        if (calc == null) {
            discountAmount = AmountUtils.scale(BigDecimal.ZERO);
            payAmount = totalAmount;
        } else if (calc.getFinalAmount() != null && calc.getFinalAmount().signum() >= 0) {
            payAmount = AmountUtils.notNegative(calc.getFinalAmount().min(totalAmount));
            discountAmount = AmountUtils.notNegative(totalAmount.subtract(payAmount));
        } else {
            discountAmount = AmountUtils.notNegative(calc.getDiscountAmount());
            payAmount = AmountUtils.notNegative(totalAmount.subtract(discountAmount));
        }
        String couponDetail = calc == null ? "{}" : JsonUtils.toJsonOrEmpty(calc);

        // 5. 落订单主表（order_no 为业务幂等键）
        OrderMain order = new OrderMain();
        order.setOrderNo(generateOrderNo());
        order.setUserId(uid);
        order.setTotalAmount(totalAmount);
        order.setDiscountAmount(discountAmount);
        order.setPayAmount(payAmount);
        order.setCouponDetail(couponDetail);
        order.setStatus(STATUS_PENDING);
        orderMainMapper.insert(order);
        Long orderId = order.getId();
        if (orderId == null) {
            throw new BizException(ResultCode.SYSTEM_ERROR, "订单创建失败");
        }

        // 6. 逐条明细（标题与单价快照）
        LocalDateTime now = LocalDateTime.now();
        for (OrderLine line : lines) {
            OrderItem oi = new OrderItem();
            oi.setOrderId(orderId);
            oi.setProductId(line.product().getId());
            oi.setProductTitle(line.product().getTitle());
            oi.setPrice(line.price());
            oi.setQuantity(line.cartItem().getQuantity());
            oi.setAmount(line.amount());
            oi.setCreateTime(now);
            orderItemMapper.insert(oi);
        }

        // 7. 乐观扣库存：影响行数 0 表示并发下已被抢占，整个事务回滚
        for (OrderLine line : lines) {
            int affected = productMapper.deductStock(line.product().getId(), line.cartItem().getQuantity());
            if (affected == 0) {
                throw new BizException(ResultCode.STOCK_NOT_ENOUGH,
                        "商品「" + line.product().getTitle() + "」库存不足");
            }
        }

        // 8. 核销券 + 清空已下单的购物车项
        if (!couponIds.isEmpty()) {
            couponService.markUsed(couponIds, orderId);
        }
        cartService.clear(uid, cartIds);

        log.info("下单成功 orderNo={} userId={} total={} discount={} pay={} coupons={}",
                order.getOrderNo(), uid, AmountUtils.format(totalAmount),
                AmountUtils.format(discountAmount), AmountUtils.format(payAmount), couponIds.size());
        return order;
    }

    // ------------------------------------------------------------------
    // 查询（全部强制 userId 过滤）
    // ------------------------------------------------------------------

    @Override
    public PageResult<OrderMain> page(Long userId, String status, long pageNum, long pageSize) {
        Long uid = requireUser(userId);
        long pn = pageNum < 1 ? 1 : pageNum;
        long ps = pageSize < 1 ? 10 : Math.min(pageSize, MAX_PAGE_SIZE);

        LambdaQueryWrapper<OrderMain> wrapper = Wrappers.<OrderMain>lambdaQuery()
                .eq(OrderMain::getUserId, uid);   // 越权防护：SQL 层强制本人
        applyStatusFilter(wrapper, status);
        wrapper.orderByDesc(OrderMain::getCreateTime).orderByDesc(OrderMain::getId);

        return PageUtils.toResult(orderMainMapper.selectPage(new Page<>(pn, ps), wrapper));
    }

    @Override
    public OrderMain getByOrderNoOrThrow(Long userId, String orderNo) {
        Long uid = requireUser(userId);
        if (!StringUtils.hasText(orderNo)) {
            throw new BizException(ResultCode.PARAM_INVALID, "订单号不能为空");
        }
        OrderMain order = orderMainMapper.selectOne(Wrappers.<OrderMain>lambdaQuery()
                .eq(OrderMain::getOrderNo, orderNo.trim())
                .last("LIMIT 1"));
        if (order == null) {
            throw BizException.notFound();
        }
        // 越权防护：存在但非本人订单，按"无权访问"拒绝，不泄漏订单内容
        if (!Objects.equals(order.getUserId(), uid)) {
            log.warn("订单越权访问拦截 userId={} orderNo={}", uid, orderNo);
            throw BizException.forbidden();
        }
        return order;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void cancel(Long userId, String orderNo) {
        // getByOrderNoOrThrow 内已做归属校验
        OrderMain order = getByOrderNoOrThrow(userId, orderNo);
        if (!STATUS_PENDING.equals(order.getStatus())) {
            throw new BizException(ResultCode.ORDER_STATE_INVALID, "仅待支付订单可以取消");
        }
        // 条件更新（CAS）：并发重复取消只有一次成功
        int updated = orderMainMapper.updateStatusIfMatch(order.getId(), STATUS_PENDING, STATUS_CANCELLED);
        if (updated == 0) {
            throw new BizException(ResultCode.ORDER_STATE_INVALID, "订单状态已变化，请刷新后重试");
        }

        // 库存回滚
        List<OrderItem> items = itemsOf(order.getId());
        for (OrderItem item : items) {
            if (item.getProductId() == null || item.getQuantity() == null || item.getQuantity() <= 0) {
                continue;
            }
            productMapper.restoreStock(item.getProductId(), item.getQuantity());
        }

        // 券退回未使用（只影响 status=1 且属于本订单的券）
        int restored = userCouponMapper.restoreByOrderId(order.getId());

        log.info("订单取消完成 orderNo={} userId={} 回滚明细={} 退回券={}",
                order.getOrderNo(), userId, items.size(), restored);
    }

    @Override
    public OrderQueryResult queryOwn(Long userId, String status, String orderNo, int limit) {
        Long uid = requireUser(userId);

        List<OrderMain> orders = new ArrayList<>();
        if (StringUtils.hasText(orderNo)) {
            // 精确单号查询也必须带 user_id，否则就是越权
            OrderMain one = orderMainMapper.selectOne(Wrappers.<OrderMain>lambdaQuery()
                    .eq(OrderMain::getUserId, uid)
                    .eq(OrderMain::getOrderNo, orderNo.trim())
                    .last("LIMIT 1"));
            if (one != null) {
                orders.add(one);
            }
        } else {
            LambdaQueryWrapper<OrderMain> wrapper = Wrappers.<OrderMain>lambdaQuery()
                    .eq(OrderMain::getUserId, uid);
            applyStatusFilter(wrapper, status);
            wrapper.orderByDesc(OrderMain::getCreateTime).orderByDesc(OrderMain::getId);
            orders = orderMainMapper.selectPage(new Page<>(1, normalizeLimit(limit)), wrapper).getRecords();
        }
        if (orders == null) {
            orders = Collections.emptyList();
        }

        // 明细标题快照（一次批量查询，避免 N+1）
        Map<Long, List<String>> titlesOfOrder = new LinkedHashMap<>();
        List<Long> orderIds = orders.stream().map(OrderMain::getId).filter(Objects::nonNull).toList();
        if (!orderIds.isEmpty()) {
            List<OrderItem> allItems = orderItemMapper.selectList(Wrappers.<OrderItem>lambdaQuery()
                    .in(OrderItem::getOrderId, orderIds)
                    .orderByAsc(OrderItem::getId));
            for (OrderItem item : allItems) {
                titlesOfOrder.computeIfAbsent(item.getOrderId(), k -> new ArrayList<>())
                        .add(item.getProductTitle());
            }
        }

        List<OrderQueryResult.OrderRow> rows = new ArrayList<>(orders.size());
        for (OrderMain order : orders) {
            rows.add(OrderQueryResult.OrderRow.builder()
                    .orderNo(order.getOrderNo())
                    .totalAmount(order.getTotalAmount())
                    .discountAmount(order.getDiscountAmount())
                    .payAmount(order.getPayAmount())
                    .status(order.getStatus())
                    .createTime(DateUtils.fmt(order.getCreateTime()))
                    .couponDetail(describeCouponDetail(order.getCouponDetail()))
                    .itemTitles(titlesOfOrder.getOrDefault(order.getId(), Collections.emptyList()))
                    .build());
        }

        // 附带"我的可用券"描述；券包查询失败不影响订单结果本身
        List<String> coupons = new ArrayList<>();
        boolean couponUnavailable = false;
        try {
            coupons = describeUsableCoupons(uid);
        } catch (RuntimeException e) {
            couponUnavailable = true;
            log.warn("查询可用券失败，降级为空列表 userId={}: {}", uid, MaskUtils.sanitizeForLog(e.getMessage()));
        }

        return OrderQueryResult.builder()
                .orders(rows)
                .coupons(coupons)
                .summary(buildSummary(rows, coupons.size(), couponUnavailable))
                .build();
    }

    @Override
    public List<OrderItem> itemsOf(Long orderId) {
        if (orderId == null) {
            return Collections.emptyList();
        }
        return orderItemMapper.selectList(Wrappers.<OrderItem>lambdaQuery()
                .eq(OrderItem::getOrderId, orderId)
                .orderByAsc(OrderItem::getId));
    }

    // ------------------------------------------------------------------
    // 内部方法
    // ------------------------------------------------------------------

    /** userId 必填，缺失一律按未登录处理 */
    private Long requireUser(Long userId) {
        if (userId == null) {
            throw new BizException(ResultCode.UNAUTHORIZED);
        }
        return userId;
    }

    private List<Long> distinctIds(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return new ArrayList<>();
        }
        return ids.stream().filter(Objects::nonNull).distinct().collect(Collectors.toList());
    }

    /**
     * 由用户券解析出参与计算的优惠规则 id。
     *
     * <p>路径：{@code user_coupon.template_id → coupon_template.promotion_id}。
     * 同时做一次本地归属校验，不依赖外部服务是否严密。
     */
    private List<Long> resolveRuleIds(Long userId, List<Long> userCouponIds) {
        if (userCouponIds.isEmpty()) {
            return new ArrayList<>();
        }
        List<UserCoupon> userCoupons = userCouponMapper.selectBatchIds(userCouponIds);
        if (userCoupons.size() != userCouponIds.size()) {
            throw new BizException(ResultCode.PARAM_INVALID, "所选优惠券不存在");
        }
        for (UserCoupon uc : userCoupons) {
            // 越权点 2：不能使用他人券
            if (!Objects.equals(uc.getUserId(), userId)) {
                log.warn("用券越权拦截 userId={} userCouponId={} owner={}", userId, uc.getId(), uc.getUserId());
                throw BizException.forbidden();
            }
        }
        Set<Long> templateIds = userCoupons.stream()
                .map(UserCoupon::getTemplateId).filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        if (templateIds.isEmpty()) {
            throw new BizException(ResultCode.PARAM_INVALID, "所选优惠券缺少模板信息");
        }
        List<Long> ruleIds = couponTemplateMapper.selectBatchIds(templateIds).stream()
                .map(CouponTemplate::getPromotionId).filter(Objects::nonNull).distinct()
                .collect(Collectors.toList());
        if (ruleIds.isEmpty()) {
            throw new BizException(ResultCode.PARAM_INVALID, "所选优惠券没有关联的优惠规则");
        }
        return ruleIds;
    }

    /** 时间戳 + 6 位随机数；极少概率撞车时重试 */
    private String generateOrderNo() {
        for (int i = 0; i < 5; i++) {
            String orderNo = ORDER_NO_TIME.format(LocalDateTime.now())
                    + String.format("%06d", ThreadLocalRandom.current().nextInt(1_000_000));
            Long exists = orderMainMapper.selectCount(Wrappers.<OrderMain>lambdaQuery()
                    .eq(OrderMain::getOrderNo, orderNo));
            if (exists == null || exists == 0) {
                return orderNo;
            }
        }
        throw new BizException(ResultCode.SYSTEM_ERROR, "订单号生成失败，请重试");
    }

    /** 状态过滤：空 / ALL 不过滤，其余按大写等值匹配 */
    private void applyStatusFilter(LambdaQueryWrapper<OrderMain> wrapper, String status) {
        if (!StringUtils.hasText(status)) {
            return;
        }
        String normalized = status.trim().toUpperCase();
        if ("ALL".equals(normalized)) {
            return;
        }
        wrapper.eq(OrderMain::getStatus, normalized);
    }

    private int normalizeLimit(int limit) {
        if (limit <= 0) {
            return DEFAULT_QUERY_LIMIT;
        }
        return Math.min(limit, MAX_QUERY_LIMIT);
    }

    /** 把我的可用券拼成人类可读描述 */
    private List<String> describeUsableCoupons(Long userId) {
        List<UserCoupon> usable = couponService.usableCoupons(userId);
        if (usable == null || usable.isEmpty()) {
            return new ArrayList<>();
        }
        Set<Long> templateIds = usable.stream()
                .map(UserCoupon::getTemplateId).filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        Map<Long, String> titleMap = templateIds.isEmpty() ? Map.of()
                : couponTemplateMapper.selectBatchIds(templateIds).stream()
                .filter(t -> t.getTitle() != null)
                .collect(Collectors.toMap(CouponTemplate::getId, CouponTemplate::getTitle, (a, b) -> a));

        List<String> descriptions = new ArrayList<>(usable.size());
        for (UserCoupon uc : usable) {
            String title = uc.getTemplateId() == null ? null : titleMap.get(uc.getTemplateId());
            StringBuilder sb = new StringBuilder(title == null ? ("优惠券#" + uc.getId()) : title);
            if (uc.getExpireAt() != null) {
                sb.append("（有效期至").append(DateUtils.fmt(uc.getExpireAt().toLocalDate())).append("）");
            }
            descriptions.add(sb.toString());
        }
        return descriptions;
    }

    /** 订单上的 coupon_detail JSON → 人类可读文本（解析失败则截断原文） */
    private String describeCouponDetail(String json) {
        if (!StringUtils.hasText(json)) {
            return null;
        }
        PromotionCalcResult calc = JsonUtils.parse(json, PromotionCalcResult.class);
        if (calc == null) {
            return MaskUtils.truncate(json, 120);
        }
        List<String> parts = new ArrayList<>();
        if (StringUtils.hasText(calc.getBestPlan())) {
            parts.add("方案：" + calc.getBestPlan());
        }
        if (calc.getDiscountAmount() != null) {
            parts.add("优惠 " + AmountUtils.format(calc.getDiscountAmount()) + " 元");
        }
        if (calc.getAppliedCoupons() != null && !calc.getAppliedCoupons().isEmpty()) {
            parts.add("用券：" + String.join("、", calc.getAppliedCoupons()));
        }
        if (calc.getSteps() != null && !calc.getSteps().isEmpty()) {
            parts.add(String.join(" → ", calc.getSteps()));
        }
        if (parts.isEmpty()) {
            return MaskUtils.truncate(json, 120);
        }
        return MaskUtils.truncate(String.join("；", parts), 300);
    }

    /** 自然语言摘要，便于大模型直接复述 */
    private String buildSummary(List<OrderQueryResult.OrderRow> rows, int couponCount, boolean couponUnavailable) {
        if (rows.isEmpty()) {
            return "没有符合条件的订单。";
        }
        Map<String, Long> byStatus = rows.stream().collect(Collectors.groupingBy(
                r -> OrderQueryResult.OrderRow.statusName(r.getStatus()), LinkedHashMap::new, Collectors.counting()));
        String statusText = byStatus.entrySet().stream()
                .map(e -> e.getKey() + " " + e.getValue() + " 笔")
                .collect(Collectors.joining("、"));
        BigDecimal totalPay = rows.stream().map(OrderQueryResult.OrderRow::getPayAmount)
                .filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal totalDiscount = rows.stream().map(OrderQueryResult.OrderRow::getDiscountAmount)
                .filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);

        StringBuilder sb = new StringBuilder();
        sb.append("共 ").append(rows.size()).append(" 笔订单（").append(statusText).append("）；")
                .append("合计优惠 ").append(AmountUtils.format(totalDiscount)).append(" 元，")
                .append("实付 ").append(AmountUtils.format(totalPay)).append(" 元；");
        if (couponUnavailable) {
            sb.append("券包信息暂时不可用。");
        } else {
            sb.append("当前有 ").append(couponCount).append(" 张可用券。");
        }
        return sb.toString();
    }
}
