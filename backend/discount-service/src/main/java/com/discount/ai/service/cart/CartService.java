package com.discount.ai.service.cart;

import com.discount.ai.model.entity.CartItem;

import java.util.List;

/**
 * 购物车服务。
 */
public interface CartService {

    List<CartItem> list(Long userId);

    CartItem add(Long userId, Long productId, Integer quantity);

    void updateQuantity(Long userId, Long cartItemId, Integer quantity);

    void remove(Long userId, Long cartItemId);

    void clear(Long userId, List<Long> cartItemIds);
}
