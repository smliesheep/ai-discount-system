package com.discount.ai.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 订单明细 order_item（无逻辑删除，随订单级联） */
@Data
@TableName("order_item")
public class OrderItem implements Serializable {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long orderId;
    private Long productId;
    /** 下单时标题快照 */
    private String productTitle;
    /** 下单时单价快照 */
    private BigDecimal price;
    private Integer quantity;
    private BigDecimal amount;
    private LocalDateTime createTime;
}
