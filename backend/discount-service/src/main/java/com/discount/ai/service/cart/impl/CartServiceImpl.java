package com.discount.ai.service.cart.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.discount.ai.common.exception.BizException;
import com.discount.ai.common.result.ResultCode;
import com.discount.ai.dao.mapper.CartItemMapper;
import com.discount.ai.dao.mapper.ProductMapper;
import com.discount.ai.model.entity.CartItem;
import com.discount.ai.model.entity.Product;
import com.discount.ai.service.cart.CartService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Objects;

/**
 * 购物车服务实现。
 *
 * <p><b>职责</b>：购物车增删改查。同一用户同一商品唯一（依赖 {@code uk_user_product}），
 * 重复加购走数量累加。
 *
 * <p><b>越权防护</b>：所有按 id 操作的入口（修改数量、删除）都先按 {@code userId} 校验归属，
 * 不属于本人一律抛 {@code FORBIDDEN}，绝不按 id 裸更新。
 *
 * <p><b>库存校验</b>：加购与改数量都要求商品上架且库存足够，累加后的数量同样校验。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CartServiceImpl implements CartService {

    /** 商品上架状态 */
    private static final int STATUS_ON_SALE = 1;
    /** 单次加购数量上限，防止恶意刷单 */
    private static final int MAX_QUANTITY = 999;

    private final CartItemMapper cartItemMapper;
    private final ProductMapper productMapper;

    @Override
    public List<CartItem> list(Long userId) {
        if (userId == null) {
            return List.of();
        }
        return cartItemMapper.selectList(new LambdaQueryWrapper<CartItem>()
                .eq(CartItem::getUserId, userId)
                .orderByDesc(CartItem::getId));
    }

    @Override
    public CartItem add(Long userId, Long productId, Integer quantity) {
        if (userId == null || productId == null) {
            throw new BizException(ResultCode.PARAM_INVALID, "用户与商品不能为空");
        }
        int addQty = normalizeQuantity(quantity);
        Product product = requireOnSaleProduct(productId);

        // 同一用户同一商品：数量累加（uk_user_product 保证唯一）
        CartItem exists = findByUserAndProduct(userId, productId);
        int targetQty = exists == null
                ? addQty
                : (exists.getQuantity() == null ? 0 : exists.getQuantity()) + addQty;
        if (targetQty > MAX_QUANTITY) {
            throw new BizException(ResultCode.PARAM_INVALID, "单个商品最多购买 " + MAX_QUANTITY + " 件");
        }
        requireStock(product, targetQty);

        if (exists == null) {
            CartItem item = new CartItem();
            item.setUserId(userId);
            item.setProductId(productId);
            item.setQuantity(targetQty);
            cartItemMapper.insert(item);
            log.info("加购 userId={} productId={} quantity={}", userId, productId, targetQty);
            return item;
        }
        cartItemMapper.update(null, new LambdaUpdateWrapper<CartItem>()
                .setSql("quantity = quantity + " + addQty)
                .eq(CartItem::getId, exists.getId())
                .eq(CartItem::getUserId, userId));
        exists.setQuantity(targetQty);
        log.info("加购累加 userId={} productId={} quantity={}", userId, productId, targetQty);
        return exists;
    }

    @Override
    public void updateQuantity(Long userId, Long cartItemId, Integer quantity) {
        if (userId == null || cartItemId == null) {
            throw new BizException(ResultCode.PARAM_INVALID, "用户与购物车条目不能为空");
        }
        int qty = normalizeQuantity(quantity);
        if (qty > MAX_QUANTITY) {
            throw new BizException(ResultCode.PARAM_INVALID, "单个商品最多购买 " + MAX_QUANTITY + " 件");
        }
        CartItem item = requireOwned(userId, cartItemId);
        Product product = requireOnSaleProduct(item.getProductId());
        requireStock(product, qty);

        cartItemMapper.update(null, new LambdaUpdateWrapper<CartItem>()
                .set(CartItem::getQuantity, qty)
                .eq(CartItem::getId, cartItemId)
                .eq(CartItem::getUserId, userId));
        log.info("修改购物车数量 userId={} cartItemId={} quantity={}", userId, cartItemId, qty);
    }

    @Override
    public void remove(Long userId, Long cartItemId) {
        if (userId == null || cartItemId == null) {
            throw new BizException(ResultCode.PARAM_INVALID, "用户与购物车条目不能为空");
        }
        requireOwned(userId, cartItemId);
        // 带上 userId 条件，双保险防越权删除
        cartItemMapper.delete(new LambdaQueryWrapper<CartItem>()
                .eq(CartItem::getId, cartItemId)
                .eq(CartItem::getUserId, userId));
        log.info("删除购物车条目 userId={} cartItemId={}", userId, cartItemId);
    }

    @Override
    public void clear(Long userId, List<Long> cartItemIds) {
        if (userId == null || cartItemIds == null || cartItemIds.isEmpty()) {
            return;
        }
        List<Long> ids = cartItemIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return;
        }
        int rows = cartItemMapper.delete(new LambdaQueryWrapper<CartItem>()
                .in(CartItem::getId, ids)
                .eq(CartItem::getUserId, userId));
        log.info("清理购物车 userId={} 请求={} 实际删除={}", userId, ids.size(), rows);
    }

    // ------------------------------------------------------------------
    // 内部工具
    // ------------------------------------------------------------------

    /** 按 id 取购物车条目并校验归属，非本人数据抛 FORBIDDEN */
    private CartItem requireOwned(Long userId, Long cartItemId) {
        CartItem item = cartItemMapper.selectById(cartItemId);
        if (item == null) {
            throw BizException.notFound();
        }
        if (!Objects.equals(item.getUserId(), userId)) {
            log.warn("越权操作购物车拦截 userId={} cartItemId={} owner={}", userId, cartItemId, item.getUserId());
            throw BizException.forbidden();
        }
        return item;
    }

    /** 商品必须存在且上架，否则视为不可购买 */
    private Product requireOnSaleProduct(Long productId) {
        Product product = productMapper.selectById(productId);
        if (product == null) {
            throw BizException.notFound();
        }
        if (product.getStatus() == null || product.getStatus() != STATUS_ON_SALE) {
            throw new BizException(ResultCode.NOT_FOUND, "商品已下架");
        }
        return product;
    }

    /** 库存必须覆盖目标数量 */
    private void requireStock(Product product, int targetQty) {
        int stock = product.getStock() == null ? 0 : product.getStock();
        if (stock < targetQty) {
            throw new BizException(ResultCode.STOCK_NOT_ENOUGH,
                    "商品【" + product.getTitle() + "】库存不足，当前仅剩 " + stock + " 件");
        }
    }

    private CartItem findByUserAndProduct(Long userId, Long productId) {
        List<CartItem> found = cartItemMapper.selectList(new LambdaQueryWrapper<CartItem>()
                .eq(CartItem::getUserId, userId)
                .eq(CartItem::getProductId, productId)
                .last("LIMIT 1"));
        return found.isEmpty() ? null : found.get(0);
    }

    /** 数量归一化：null/非正数按 1 计 */
    private static int normalizeQuantity(Integer quantity) {
        return quantity == null || quantity <= 0 ? 1 : quantity;
    }
}
