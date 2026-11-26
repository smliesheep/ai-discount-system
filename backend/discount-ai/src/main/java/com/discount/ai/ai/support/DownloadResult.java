package com.discount.ai.ai.support;

import lombok.Builder;
import lombok.Data;

/**
 * 文件产出结果（{@code ResourceDownloadTool} 与 {@code PdfGenerateTool} 共用出参）。
 *
 * <p>字段名即模型看到的 JSON 键名：{@code url} 是<b>带签名与有效期</b>的受控下载地址，
 * 模型可以直接把它呈现给用户点击；{@code size} 与 {@code fileName} 用于让模型
 * 向用户复述"生成了什么、多大"。
 */
@Data
@Builder
public class DownloadResult {

    /** 带签名的受控下载地址（可直接给用户） */
    private String url;

    /** 文件字节数 */
    private Long size;

    /** 文件名（含扩展名） */
    private String fileName;
}
