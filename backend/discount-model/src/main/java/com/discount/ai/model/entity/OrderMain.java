package com.discount.ai.model.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 订单主表 order_main */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("order_main")
public class OrderMain extends BaseEntity {

    /** 业务单号（幂等键） */
    private String orderNo;
    private Long userId;
    /** 商品总额 */
    private BigDecimal totalAmount;
    /** 优惠总额 */
    private BigDecimal discountAmount;
    /** 实付 */
    private BigDecimal payAmount;
    /** 所用券快照 + 计算过程 JSON */
    private String couponDetail;
    /** PENDING / PAID / CANCELLED / CLOSED */
    private String status;
    private LocalDateTime payTime;
    private String remark;
}
