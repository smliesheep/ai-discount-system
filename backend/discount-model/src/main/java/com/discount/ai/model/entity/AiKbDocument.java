package com.discount.ai.model.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/** 知识库文档 ai_kb_document */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("ai_kb_document")
public class AiKbDocument extends BaseEntity {

    /** 业务唯一键，如 promotion:12 */
    private String docKey;
    private String title;
    /** PROMOTION / COUPON / PRODUCT / POLICY / MANUAL */
    private String docType;
    /** MYSQL_ETL / MANUAL */
    private String sourceType;
    private String sourceTable;
    private Long sourceId;
    private String content;
    /** 内容变化则 +1，用于幂等去重 */
    private Integer version;
    /** 正文 SHA-256 */
    private String contentHash;
    private Integer chunkCount;
    /** PENDING / SUCCESS / FAILED */
    private String embedStatus;
    private LocalDateTime effectiveFrom;
    private LocalDateTime effectiveTo;
}
