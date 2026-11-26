package com.discount.ai.model.dto.web;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

import java.io.Serializable;

/**
 * 知识库检索测试入参（见《开发设计文档》8.2.6 第 41 条）。
 */
@Data
public class KbSearchReq implements Serializable {

    @NotBlank(message = "不能为空")
    private String query;

    /** 返回条数；为空用配置默认值 app.ai.rag.top-k */
    private Integer topK;

    /**
     * 元信息过滤表达式（Spring AI 可移植语法），例如：
     * {@code docType == 'PROMOTION'}、{@code categoryId == 1}、{@code price <= 200.0}。
     * 为空时服务端自动附加"仅未过期"条件。
     */
    private String filter;

    /**
     * 相似度阈值覆盖（排查用）。为空用配置默认值；
     * 设为 0 可看到全部候选及其实分数，用于区分“没召回”与“分数不够被阈值过滤”。
     */
    private Double threshold;
}
