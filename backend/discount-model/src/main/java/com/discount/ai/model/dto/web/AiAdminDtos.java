package com.discount.ai.model.dto.web;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;

/**
 * 知识库管理（{@code /api/ai/kb}）接口的请求体（web 层入参）。
 */
public final class AiAdminDtos {

    private AiAdminDtos() {
    }

    /** POST /api/ai/kb/etl/run —— 全量或增量重建向量库 */
    public record EtlRunReq(
            @NotBlank(message = "不能为空")
            @Pattern(regexp = "FULL|INCREMENTAL", message = "只能是 FULL 或 INCREMENTAL")
            String type) {
    }

    /** POST /api/ai/kb/documents —— 人工上传知识文档 */
    public record KbDocumentCreateReq(
            @NotBlank(message = "不能为空")
            @Size(max = 255, message = "长度不能超过 255")
            String title,

            @NotBlank(message = "不能为空")
            @Pattern(regexp = "PROMOTION|COUPON|PRODUCT|POLICY|MANUAL", message = "取值不合法")
            String docType,

            @NotBlank(message = "不能为空")
            String content,

            LocalDateTime effectiveTo) {
    }

    /** PUT /api/ai/kb/documents/{id} —— 修改文档（版本号 +1，触发重新向量化） */
    public record KbDocumentUpdateReq(
            @NotBlank(message = "不能为空")
            @Size(max = 255, message = "长度不能超过 255")
            String title,

            @NotBlank(message = "不能为空")
            String content) {
    }
}
