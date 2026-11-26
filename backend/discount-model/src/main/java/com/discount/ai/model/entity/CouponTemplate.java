package com.discount.ai.model.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/** 券模板 coupon_template */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("coupon_template")
public class CouponTemplate extends BaseEntity {

    private Long promotionId;
    private String title;
    /** 发放总量，0 表示不限 */
    private Integer totalCount;
    private Integer issuedCount;
    private Integer perUserLimit;
    /** 领取后有效天数 */
    private Integer validDays;
    private LocalDateTime effectiveFrom;
    private LocalDateTime effectiveTo;
    /** 1 启用 0 停用 */
    private Integer status;
}
