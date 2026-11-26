package com.discount.ai.service.order;

import com.discount.ai.common.result.PageResult;
import com.discount.ai.model.dto.order.OrderQueryResult;
import com.discount.ai.model.entity.OrderMain;

import java.util.List;

/**
 * 订单服务。
 *
 * <p><b>安全约束</b>：本接口所有查询方法都必须带 {@code userId} 参数并在实现内强制过滤，
 * 以支撑 {@code OrderQueryTool} 的"只能查本人数据"要求（见《开发设计文档》7.5.7）。
 */
public interface OrderService {

    /** 提交订单：重新计算金额（防篡改），落订单与明细，核销券 */
    OrderMain submit(Long userId, List<Long> cartItemIds, List<Long> userCouponIds);

    PageResult<OrderMain> page(Long userId, String status, long pageNum, long pageSize);

    OrderMain getByOrderNoOrThrow(Long userId, String orderNo);

    void cancel(Long userId, String orderNo);

    /** 供 OrderQueryTool：查询本人订单 */
    OrderQueryResult queryOwn(Long userId, String status, String orderNo, int limit);

    /** 订单明细（含商品快照） */
    List<com.discount.ai.model.entity.OrderItem> itemsOf(Long orderId);
}
