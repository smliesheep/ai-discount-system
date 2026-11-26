package com.discount.ai.ai.observe;

import com.discount.ai.common.constant.AiConstants;
import com.discount.ai.common.exception.BizException;
import com.discount.ai.common.result.ResultCode;
import com.discount.ai.dao.mapper.AiTokenUsageMapper;
import com.discount.ai.model.entity.AiTokenUsage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.LocalDate;

/**
 * token 用量记录与配额控制（见《开发设计文档》7.2.5、10.1 E2）。
 *
 * <p>记录失败只告警不抛异常：用量统计是观测能力，不应因为统计写库失败而让用户对话失败。
 * 配额超限则必须拦截——这是成本控制的硬边界。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TokenUsageRecorder {

    private final AiTokenUsageMapper usageMapper;

    @Value("${app.ai.quota.daily-token-limit:200000}")
    private long dailyTokenLimit;

    /** 记录一次模型调用的用量（记录失败不影响主流程） */
    public void record(Long userId, String conversationId, String model, String scene,
                       Integer promptTokens, Integer completionTokens) {
        try {
            int p = promptTokens == null ? 0 : promptTokens;
            int c = completionTokens == null ? 0 : completionTokens;
            AiTokenUsage usage = new AiTokenUsage();
            usage.setUserId(userId);
            usage.setConversationId(conversationId);
            usage.setModel(model);
            usage.setScene(scene);
            usage.setPromptTokens(p);
            usage.setCompletionTokens(c);
            usage.setTotalTokens(p + c);
            usage.setUsageDate(LocalDate.now());
            usageMapper.insert(usage);
        } catch (Exception e) {
            log.warn("token 用量记录失败 userId={} scene={}: {}", userId, scene, e.getMessage());
        }
    }

    /** 当日累计用量 */
    public long todayUsage(Long userId) {
        try {
            Long sum = usageMapper.sumTokensByUserAndDate(userId, LocalDate.now());
            return sum == null ? 0L : sum;
        } catch (Exception e) {
            log.warn("查询当日用量失败: {}", e.getMessage());
            return 0L;
        }
    }

    /**
     * 配额校验：超限抛 {@link ResultCode#RATE_LIMIT_EXCEEDED}。
     * 在对话入口调用，避免"聊到一半才失败"。
     */
    /** 启动时打印配额策略，避免"以为没限额、其实被拦"的误判 */
    @jakarta.annotation.PostConstruct
    void logQuotaPolicy() {
        if (dailyTokenLimit <= 0) {
            log.info("每日 token 配额：不限量（app.ai.quota.daily-token-limit=0）");
        } else {
            log.info("每日 token 配额：{}（每用户/每日）", dailyTokenLimit);
        }
    }

    public void checkQuota(Long userId) {
        if (dailyTokenLimit <= 0) {
            return;
        }
        long used = todayUsage(userId);
        if (used >= dailyTokenLimit) {
            log.warn("用户 {} 当日 token 已达上限 {}（已用 {}）", userId, dailyTokenLimit, used);
            throw new BizException(ResultCode.RATE_LIMIT_EXCEEDED,
                    "今日 AI 用量已达上限（" + used + "/" + dailyTokenLimit + "），请明日再试");
        }
    }

    public long dailyLimit() {
        return dailyTokenLimit;
    }

    /** 场景常量便捷方法，避免各处硬编码字符串 */
    public static String sceneChat() {
        return AiConstants.SCENE_CHAT;
    }
}
