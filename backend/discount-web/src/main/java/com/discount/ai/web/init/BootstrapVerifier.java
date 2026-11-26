package com.discount.ai.web.init;

import com.discount.ai.common.cache.CacheService;
import com.discount.ai.dao.mapper.AiKbDocumentMapper;
import com.discount.ai.dao.mapper.ProductMapper;
import com.discount.ai.dao.mapper.PromotionRuleMapper;
import com.discount.ai.dao.mapper.SysPermissionMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 启动自检：把"配置写错/初始化脚本没跑"这类问题在启动阶段就暴露出来，
 * 而不是等到用户点开页面才报错。
 *
 * <p>只做只读探测，不修改任何数据；任何一项失败都只告警不阻断启动，
 * 因为 AI 与向量库可以降级运行，不应因外部依赖缺失导致整个应用起不来。
 */
@Slf4j
@Component
@Order(2)
@RequiredArgsConstructor
public class BootstrapVerifier implements ApplicationRunner {

    private final ProductMapper productMapper;
    private final PromotionRuleMapper promotionRuleMapper;
    private final SysPermissionMapper permissionMapper;
    private final AiKbDocumentMapper kbDocumentMapper;
    private final CacheService cacheService;

    /** 用于按名称解析向量库 Bean（@Primary 会导致按类型解析拿错库） */
    private final org.springframework.context.ApplicationContext applicationContext;

    /** 向量库 JdbcTemplate 的 Bean 名称 */
    private static final String VECTOR_JDBC_BEAN = "vectorJdbcTemplate";

    @Override
    public void run(ApplicationArguments args) {
        StringBuilder report = new StringBuilder("\n================ 启动自检 ================\n");
        report.append(row("业务库 MySQL", probe(() -> productMapper.selectCount(null) + " 件商品")));
        report.append(row("优惠规则", probe(() -> promotionRuleMapper.selectCount(null) + " 条")));
        report.append(row("权限点", probe(() -> permissionMapper.selectCount(null) + " 条")));
        report.append(row("知识库文档", probe(() -> kbDocumentMapper.selectCount(null) + " 篇")));
        report.append(row("缓存后端", cacheService.backendName() + (cacheService.ping() ? " (可用)" : " (不可用)")));
        report.append(row("向量库 PG", probe(() -> {
            JdbcTemplate jt = vectorJdbc();
            if (jt == null) {
                return "未装配（缺少 Embedding Provider，RAG 降级关闭）";
            }
            Long count = jt.queryForObject("SELECT count(*) FROM vector_store", Long.class);
            // pgvector 的 atttypmod 本身就是维度；写成 atttypmod - 4 是 VARCHAR 的经验，
            // 用在 vector 上会把 1024 维误报成 1020 维。
            String type = jt.queryForObject(
                    "SELECT format_type(atttypid, atttypmod) FROM pg_attribute "
                            + "WHERE attrelid='vector_store'::regclass AND attname='embedding'",
                    String.class);
            return count + " 条向量, 类型 " + type;
        })));
        report.append("==========================================");
        log.info(report.toString());
    }

    /**
     * 按 Bean <b>名称</b>取向量库 JdbcTemplate。
     *
     * <p><b>为什么不能按类型取</b>：容器里同时存在 {@code jdbcTemplate}（业务库 MySQL，标了
     * {@code @Primary}）与 {@code vectorJdbcTemplate}（向量库 PostgreSQL）。
     * {@code ObjectProvider.getIfAvailable()} 无参时按类型解析，会拿到 {@code @Primary} 的那个，
     * 于是本自检把 {@code SELECT count(*) FROM vector_store} 发到 MySQL 上，
     * 启动日志出现 "向量库 PG: 不可用 -> bad SQL grammar"——而实际 pgvector 完全正常。
     * 这种"健康时报故障"的假告警会把真正的故障淹没。
     */
    private JdbcTemplate vectorJdbc() {
        try {
            return applicationContext.getBean(VECTOR_JDBC_BEAN, JdbcTemplate.class);
        } catch (Exception e) {
            log.debug("向量库 JdbcTemplate 不可用: {}", e.getMessage());
            return null;
        }
    }

    private String row(String name, String value) {
        return String.format("  %-14s : %s%n", name, value);
    }

    private String probe(Probe p) {
        try {
            return String.valueOf(p.get());
        } catch (Exception e) {
            String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            return "不可用 -> " + (msg.length() > 120 ? msg.substring(0, 120) + "..." : msg);
        }
    }

    @FunctionalInterface
    private interface Probe {
        Object get() throws Exception;
    }
}
