package com.discount.ai.ai.support;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 运行时日志级别开关：通过 HTTP 诊断端点动态调整，避免为了看一条请求体而重启服务。
 *
 * <p>用途：排查"工具调用未生效""模型返回格式异常"这类问题时，
 * 需要看到 Spring AI 实际发出的请求体与收到的响应体。
 * 反复改 yml、重启、再复现的成本很高（尤其是需要真实 LLM 调用的场景）。
 *
 * <p>安全：只允许在 {@code app.diag.enabled=true} 时生效，生产默认关闭。
 */
@Slf4j
@Component
public class RuntimeLogLevelSwitch {

    @Value("${app.diag.log-switch-enabled:true}")
    private boolean enabled;

    @PostConstruct
    public void init() {
        log.debug("运行时日志级别开关: {}", enabled ? "已启用" : "已禁用");
    }

    /**
     * 把指定 logger 调整为指定级别。
     *
     * @param loggerName 例如 org.springframework.ai.openai
     * @param levelName  TRACE / DEBUG / INFO / WARN / ERROR
     * @return 实际生效的级别
     */
    public String setLevel(String loggerName, String levelName) {
        if (!enabled) {
            return "DISABLED（app.diag.log-switch-enabled=false）";
        }
        LoggerContext ctx = (LoggerContext) LoggerFactory.getILoggerFactory();
        ch.qos.logback.classic.Logger logger = ctx.getLogger(loggerName);
        Level level = Level.toLevel(levelName, Level.DEBUG);
        logger.setLevel(level);
        log.info("日志级别已调整: {} -> {}", loggerName, level);
        return logger.getEffectiveLevel().toString();
    }

    /** 批量打开 Spring AI 相关 logger，用于抓取请求/响应体 */
    public String enableAiVerbose() {
        StringBuilder sb = new StringBuilder();
        for (String n : new String[]{
                "org.springframework.ai.openai",
                "org.springframework.ai.chat.client",
                "org.springframework.ai.model",
                "org.springframework.ai.tool",
                "reactor.netty.http.client",
                "org.springframework.web.client"}) {
            sb.append(n).append('=').append(setLevel(n, "DEBUG")).append("; ");
        }
        return sb.toString();
    }
}
