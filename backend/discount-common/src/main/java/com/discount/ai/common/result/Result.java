package com.discount.ai.common.result;

import lombok.Data;

import java.io.Serializable;

/**
 * 统一响应结构：{@code {"code":"A0000","message":"ok","data":{...}}}
 */
@Data
public class Result<T> implements Serializable {

    private String code;
    private String message;
    private T data;

    public static <T> Result<T> ok(T data) {
        return build(ResultCode.SUCCESS.getCode(), ResultCode.SUCCESS.getMessage(), data);
    }

    public static Result<Void> ok() {
        return build(ResultCode.SUCCESS.getCode(), ResultCode.SUCCESS.getMessage(), null);
    }

    public static <T> Result<T> fail(ResultCode rc) {
        return build(rc.getCode(), rc.getMessage(), null);
    }

    public static <T> Result<T> fail(ResultCode rc, String message) {
        return build(rc.getCode(), message, null);
    }

    public static <T> Result<T> build(String code, String message, T data) {
        Result<T> r = new Result<>();
        r.code = code;
        r.message = message;
        r.data = data;
        return r;
    }

    public boolean isSuccess() {
        return ResultCode.SUCCESS.getCode().equals(code);
    }
}
