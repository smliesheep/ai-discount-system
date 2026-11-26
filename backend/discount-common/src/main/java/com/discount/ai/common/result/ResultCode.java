package com.discount.ai.common.result;

import lombok.Getter;
import org.springframework.http.HttpStatus;

/**
 * 统一错误码（见《开发设计文档》8.4 节）。
 *
 * <p>编码规则：A + 2 位分类 + 2 位序号
 * <ul>
 *   <li>02 认证</li>
 *   <li>03 授权</li>
 *   <li>04 客户端/业务</li>
 *   <li>05 AI 能力</li>
 *   <li>06 系统</li>
 * </ul>
 */
@Getter
public enum ResultCode {

    SUCCESS("A0000", "ok", HttpStatus.OK),

    // ---------------- 认证 ----------------
    UNAUTHORIZED("A0201", "请先登录", HttpStatus.UNAUTHORIZED),
    BAD_CREDENTIALS("A0202", "账号或密码错误", HttpStatus.OK),
    ACCOUNT_DISABLED("A0203", "账号已被禁用，请联系管理员", HttpStatus.OK),
    TOKEN_NOT_REFRESHABLE("A0204", "登录已过期，请重新登录", HttpStatus.UNAUTHORIZED),

    // ---------------- 授权 ----------------
    FORBIDDEN("A0301", "无操作权限", HttpStatus.FORBIDDEN),

    // ---------------- 业务 ----------------
    USERNAME_EXISTS("A0401", "该用户名已被注册", HttpStatus.OK),
    PARAM_INVALID("A0402", "参数错误", HttpStatus.BAD_REQUEST),
    FILE_TYPE_NOT_ALLOWED("A0403", "不支持的文件类型", HttpStatus.OK),
    NOT_FOUND("A0404", "内容不存在或已删除", HttpStatus.NOT_FOUND),
    FILE_EXPIRED("A0405", "文件已过期，请重新生成", HttpStatus.NOT_FOUND),
    DUPLICATE_REQUEST("A0409", "请勿重复提交", HttpStatus.OK),
    COUPON_SOLD_OUT("A0410", "该优惠券已领完", HttpStatus.OK),
    STOCK_NOT_ENOUGH("A0411", "库存不足", HttpStatus.OK),
    AMOUNT_CHANGED("A0412", "价格已变化，请重新确认", HttpStatus.OK),
    ORDER_STATE_INVALID("A0413", "当前订单状态不支持该操作", HttpStatus.OK),
    RATE_LIMIT_EXCEEDED("A0429", "操作过于频繁，请稍后再试", HttpStatus.TOO_MANY_REQUESTS),

    // ---------------- AI ----------------
    MODEL_UNAVAILABLE("A0501", "AI 服务暂时不可用，请稍后重试", HttpStatus.OK),
    VECTOR_STORE_UNAVAILABLE("A0502", "知识库暂时不可用", HttpStatus.OK),
    TOOL_EXEC_FAILED("A0503", "工具执行失败", HttpStatus.OK),
    MAX_TOOL_ROUNDS_EXCEEDED("A0504", "任务过于复杂，请拆分提问", HttpStatus.OK),
    SSE_SEND_FAILED("A0505", "连接已中断", HttpStatus.OK),

    // ---------------- 系统 ----------------
    SYSTEM_ERROR("A0600", "系统繁忙，请稍后重试", HttpStatus.INTERNAL_SERVER_ERROR),
    PATH_TRAVERSAL_REJECTED("A0601", "非法的文件路径", HttpStatus.OK);

    private final String code;
    private final String message;
    private final HttpStatus httpStatus;

    ResultCode(String code, String message, HttpStatus httpStatus) {
        this.code = code;
        this.message = message;
        this.httpStatus = httpStatus;
    }
}
