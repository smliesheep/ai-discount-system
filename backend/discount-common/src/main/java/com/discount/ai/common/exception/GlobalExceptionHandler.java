package com.discount.ai.common.exception;

import cn.dev33.satoken.exception.NotLoginException;
import cn.dev33.satoken.exception.NotPermissionException;
import cn.dev33.satoken.exception.NotRoleException;
import com.discount.ai.common.result.Result;
import com.discount.ai.common.result.ResultCode;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.stream.Collectors;

/**
 * 全局异常处理器：把各类异常统一转换为 {@link Result} 结构。
 * 见《开发设计文档》7.7.3。
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    /** 业务异常：使用携带的错误码与 HTTP 状态 */
    @ExceptionHandler(BizException.class)
    public ResponseEntity<Result<Void>> handleBiz(BizException e) {
        ResultCode rc = e.getResultCode();
        if (rc.getHttpStatus().is5xxServerError()) {
            log.error("业务异常(5xx) code={} msg={}", rc.getCode(), e.getMessage(), e);
        } else {
            log.info("业务异常 code={} msg={}", rc.getCode(), e.getMessage());
        }
        return ResponseEntity.status(rc.getHttpStatus())
                .body(Result.fail(rc, e.getMessage()));
    }

    /** 参数校验失败（@RequestBody + @Valid） */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Result<Void>> handleInvalid(MethodArgumentNotValidException e) {
        String msg = e.getBindingResult().getFieldErrors().stream()
                .map(this::fieldMessage)
                .collect(Collectors.joining("; "));
        return badRequest(msg);
    }

    /** 参数校验失败（表单绑定） */
    @ExceptionHandler(BindException.class)
    public ResponseEntity<Result<Void>> handleBind(BindException e) {
        String msg = e.getBindingResult().getFieldErrors().stream()
                .map(this::fieldMessage)
                .collect(Collectors.joining("; "));
        return badRequest(msg);
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<Result<Void>> handleMissingParam(MissingServletRequestParameterException e) {
        return badRequest("缺少参数：" + e.getParameterName());
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Result<Void>> handleTypeMismatch(MethodArgumentTypeMismatchException e) {
        return badRequest("参数类型错误：" + e.getName());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Result<Void>> handleUnreadable(HttpMessageNotReadableException e) {
        return badRequest("请求体格式错误");
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<Result<Void>> handleMethod(HttpRequestMethodNotSupportedException e) {
        return ResponseEntity.status(ResultCode.PARAM_INVALID.getHttpStatus())
                .body(Result.fail(ResultCode.PARAM_INVALID, "不支持的请求方法：" + e.getMethod()));
    }

    /** 静态资源/接口不存在 */
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<Result<Void>> handleNoResource(NoResourceFoundException e) {
        return ResponseEntity.status(ResultCode.NOT_FOUND.getHttpStatus())
                .body(Result.fail(ResultCode.NOT_FOUND));
    }

    /** Sa-Token 未登录 */
    @ExceptionHandler(NotLoginException.class)
    public ResponseEntity<Result<Void>> handleNotLogin(NotLoginException e, HttpServletRequest req) {
        log.debug("未登录访问: {} {}", req.getMethod(), req.getRequestURI());
        return ResponseEntity.status(ResultCode.UNAUTHORIZED.getHttpStatus())
                .body(Result.fail(ResultCode.UNAUTHORIZED));
    }

    /** Sa-Token 注解式权限校验失败 */
    @ExceptionHandler({NotPermissionException.class, NotRoleException.class})
    public ResponseEntity<Result<Void>> handleNotPermission(Exception e, HttpServletRequest req) {
        log.warn("权限拒绝: {} {} - {}", req.getMethod(), req.getRequestURI(), e.getMessage());
        return ResponseEntity.status(ResultCode.FORBIDDEN.getHttpStatus())
                .body(Result.fail(ResultCode.FORBIDDEN));
    }

    /** 兜底 */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<Result<Void>> handleOther(Exception e, HttpServletRequest req) {
        log.error("未处理异常: {} {}", req.getMethod(), req.getRequestURI(), e);
        return ResponseEntity.status(ResultCode.SYSTEM_ERROR.getHttpStatus())
                .body(Result.fail(ResultCode.SYSTEM_ERROR));
    }

    private ResponseEntity<Result<Void>> badRequest(String message) {
        return ResponseEntity.status(ResultCode.PARAM_INVALID.getHttpStatus())
                .body(Result.fail(ResultCode.PARAM_INVALID, message));
    }

    private String fieldMessage(FieldError fe) {
        return fe.getField() + " " + (fe.getDefaultMessage() == null ? "非法" : fe.getDefaultMessage());
    }
}
