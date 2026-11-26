package com.discount.ai.common.exception;

import com.discount.ai.common.result.ResultCode;
import lombok.Getter;

/**
 * 业务异常：由全局异常处理器转换为统一响应。
 */
@Getter
public class BizException extends RuntimeException {

    private final ResultCode resultCode;

    public BizException(ResultCode resultCode) {
        super(resultCode.getMessage());
        this.resultCode = resultCode;
    }

    public BizException(ResultCode resultCode, String message) {
        super(message);
        this.resultCode = resultCode;
    }

    public BizException(ResultCode resultCode, String message, Throwable cause) {
        super(message, cause);
        this.resultCode = resultCode;
    }

    // ---- 便捷构造 ----

    public static BizException of(ResultCode rc) {
        return new BizException(rc);
    }

    public static BizException notFound() {
        return new BizException(ResultCode.NOT_FOUND);
    }

    public static BizException forbidden() {
        return new BizException(ResultCode.FORBIDDEN);
    }
}
