package com.discount.ai.web.controller;

import cn.dev33.satoken.stp.StpUtil;
import com.discount.ai.common.result.Result;
import com.discount.ai.model.dto.web.ShopDtos;
import com.discount.ai.model.entity.CartItem;
import com.discount.ai.service.cart.CartService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 购物车接口。所有操作都带当前登录用户 id，
 * 服务层按 userId 过滤，前端传入的 id 无法越权操作他人购物车。
 */
@RestController
@RequestMapping("/api/cart")
@RequiredArgsConstructor
public class CartController {

    private final CartService cartService;

    @GetMapping("/list")
    public Result<List<CartItem>> list() {
        return Result.ok(cartService.list(StpUtil.getLoginIdAsLong()));
    }

    @PostMapping("/add")
    public Result<CartItem> add(@Valid @RequestBody ShopDtos.CartAddReq req) {
        return Result.ok(cartService.add(StpUtil.getLoginIdAsLong(), req.productId(), req.quantity()));
    }

    @PutMapping("/{id}")
    public Result<Void> update(@PathVariable Long id, @Valid @RequestBody ShopDtos.CartUpdateReq req) {
        cartService.updateQuantity(StpUtil.getLoginIdAsLong(), id, req.quantity());
        return Result.ok();
    }

    @DeleteMapping("/{id}")
    public Result<Void> remove(@PathVariable Long id) {
        cartService.remove(StpUtil.getLoginIdAsLong(), id);
        return Result.ok();
    }
}
