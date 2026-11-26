package com.discount.ai.model.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/** 用户券 user_coupon */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("user_coupon")
public class UserCoupon extends BaseEntity {

    private Long userId;
    private Long templateId;
    /** 幂等键：防重复领取 */
    private String bizNo;
    /** 0 未使用 1 已使用 2 已过期 */
    private Integer status;
    private LocalDateTime receivedAt;
    private LocalDateTime usedAt;
    private LocalDateTime expireAt;
    private Long orderId;
}
