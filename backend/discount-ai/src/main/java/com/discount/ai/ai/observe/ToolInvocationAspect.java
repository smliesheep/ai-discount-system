package com.discount.ai.ai.observe;

import com.discount.ai.ai.support.ToolContextHelper;
import com.discount.ai.common.constant.AiConstants;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.lang.reflect.Method;
import java.util.Arrays;

/**
 * 工具调用切面（见《开发设计文档》7.5.8）。
 *
 * <p>拦截所有标注 {@code @Tool} 的方法，统一处理四件事：
 * <ol>
 *   <li>记录调用开始（推送 {@code tool_call} 事件，前端立刻出现"执行中"卡片）；</li>
 *   <li>计耗时；</li>
 *   <li>成功/失败判定（约定：工具返回带 {@code success} 字段的对象时以该字段为准）；</li>
 *   <li>落库 + 推送 {@code tool_result} 事件。</li>
 * </ol>
 *
 * <p><b>不吞异常</b>：本切面 {@code finally} 里记录后原样抛出。
 * 工具内部已按约定自行捕获异常并返回失败结构（见各 Tool 的 javadoc），
 * 因此这里的异常是"未预期的实现错误"，应当让上层感知而不是静默。
 */
@Slf4j
@Aspect
@Component
@Order(10)
@RequiredArgsConstructor
public class ToolInvocationAspect {

    private final ToolCallRecorder recorder;

    @Around("@annotation(org.springframework.ai.tool.annotation.Tool)")
    public Object around(ProceedingJoinPoint pjp) throws Throwable {
        MethodSignature sig = (MethodSignature) pjp.getSignature();
        Method method = sig.getMethod();
        String toolName = resolveToolName(method, sig);

        Object[] args = pjp.getArgs();
        ToolContext toolContext = findToolContext(args);
        String conversationId = ToolContextHelper.conversationId(toolContext);
        Long sessionId = ToolContextHelper.sessionId(toolContext);
        Long userId = ToolContextHelper.userId(toolContext);

        String argsJson = safeJson(filterContextArg(args));
        // callId 只生成一次，并原样传给 record：tool_call 与 tool_result 必须同 id，
        // 前端才能把结果回填到同一张卡片。否则会出现"一张执行中 + 一张已成功"的重复卡片，
        // 且原卡片最终被判定为失败（用户看到"未收到执行结果"）。
        String callId = recorder.notifyStart(conversationId, toolName, argsJson, 1);

        long start = System.currentTimeMillis();
        Object result = null;
        Throwable error = null;
        try {
            result = pjp.proceed();
            return result;
        } catch (Throwable t) {
            error = t;
            throw t;
        } finally {
            int cost = (int) (System.currentTimeMillis() - start);
            boolean success = error == null && isSuccess(result);
            String digest = safeJson(result);
            String errorMsg = error == null ? null : (error.getMessage() == null
                    ? error.getClass().getSimpleName() : error.getMessage());

            try {
                recorder.record(conversationId, sessionId, userId, toolName, argsJson, digest,
                        success, errorMsg, cost, callId);
            } catch (Exception e) {
                // 记录本身再失败也不能影响主流程
                log.warn("记录工具调用失败 tool={}: {}", toolName, e.getMessage());
            }
        }
    }

    /** 优先用 @Tool 的 name 属性，其次用方法名 */
    private String resolveToolName(Method method, MethodSignature sig) {
        try {
            org.springframework.ai.tool.annotation.Tool annotation =
                    method.getAnnotation(org.springframework.ai.tool.annotation.Tool.class);
            if (annotation != null && annotation.name() != null && !annotation.name().isBlank()) {
                return annotation.name();
            }
        } catch (Exception ignore) {
            // 注解读取失败时退回方法名
        }
        return sig.getName();
    }

    /** ToolContext 通常由 Spring AI 作为最后一个参数注入，这里按类型查找更稳 */
    private ToolContext findToolContext(Object[] args) {
        if (args == null) {
            return null;
        }
        for (Object a : args) {
            if (a instanceof ToolContext tc) {
                return tc;
            }
        }
        return null;
    }

    /** 从参数里剔除 ToolContext，避免把内部上下文写进日志 */
    private Object[] filterContextArg(Object[] args) {
        if (args == null) {
            return new Object[0];
        }
        return Arrays.stream(args).filter(a -> !(a instanceof ToolContext)).toArray();
    }

    /**
     * 成败判定：工具返回对象若带 {@code success} 字段则以它为准
     * （本项目所有工具都返回 {@code ToolResult}），否则非 null 即视为成功。
     */
    private boolean isSuccess(Object result) {
        if (result == null) {
            return false;
        }
        try {
            Method m = result.getClass().getMethod("success");
            Object v = m.invoke(result);
            if (v instanceof Boolean b) {
                return b;
            }
        } catch (NoSuchMethodException ignore) {
            // 无 success 字段，按非 null 处理
        } catch (Exception e) {
            log.debug("读取工具返回的 success 字段失败: {}", e.getMessage());
        }
        return true;
    }

    private String safeJson(Object o) {
        if (o == null) {
            return null;
        }
        try {
            String json = recorder.toJson(o);
            if (json == null) {
                return String.valueOf(o);
            }
            return json.length() > 4000 ? json.substring(0, 4000) + "...(truncated)" : json;
        } catch (Exception e) {
            return String.valueOf(o);
        }
    }

    /** 便于子类/测试使用的常量透传 */
    public static String conversationIdKey() {
        return AiConstants.CTX_CONVERSATION_ID;
    }
}
