package com.discount.ai.ai.tool;

/**
 * 工具统一返回值（契约见《开发设计文档》7.5）。
 *
 * <p><b>为什么所有工具都必须返回它</b>：工具方法由 Spring AI 在响应式流
 * （{@code Flux}）中被调用。一旦工具向外抛异常，异常会沿着流冒泡并直接打断
 * 正在进行的流式对话——用户看到的是"回答到一半突然断掉"。
 * 因此约定：<b>工具内部捕获一切异常并转成 {@link #fail(String)}</b>，
 * 由模型读取 {@code message} 后决定是重试、换条件还是告知用户。
 *
 * <p><b>字段约定</b>：
 * <ul>
 *   <li>{@code success}：成败标志。工具调用切面（{@code ToolInvocationAspect}）
 *       反射读取该字段判定成功/失败，用于落库与前端"工具卡片"着色，字段名不可改；</li>
 *   <li>{@code data}：成功时的业务数据；失败时为 {@code null}；
 *   <li>{@code message}：失败原因（面向模型的中文话术，写清"下一步该怎么办"）；
 *       成功时可为 {@code null} 或补充说明。</li>
 * </ul>
 *
 * <p><b>安全边界</b>：本类不承载任何用户私有数据，只是通用信封。
 *
 * @param <T> 业务数据类型
 */
public record ToolResult<T>(boolean success, T data, String message) {

    /** 成功：携带数据 */
    public static <T> ToolResult<T> ok(T data) {
        return new ToolResult<>(true, data, null);
    }

    /** 成功：携带数据与补充说明（例如"已截断到 4000 字"） */
    public static <T> ToolResult<T> ok(T data, String message) {
        return new ToolResult<>(true, data, message);
    }

    /**
     * 失败：只带原因，不带数据。
     *
     * <p>{@code message} 应当写成"模型能据此采取下一步动作"的话术，
     * 例如"未配置搜索服务，请基于站内数据作答"，而不是"error"。
     */
    public static <T> ToolResult<T> fail(String message) {
        return new ToolResult<>(false, null, message);
    }
}
