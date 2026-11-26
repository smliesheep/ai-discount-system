package com.discount.ai.web.controller;

import cn.dev33.satoken.stp.StpUtil;
import com.discount.ai.common.cache.CacheService;
import com.discount.ai.ai.rag.KbSearchService;
import com.discount.ai.common.result.PageResult;
import com.discount.ai.common.result.Result;
import com.discount.ai.common.result.ResultCode;
import com.discount.ai.dao.mapper.ProductMapper;
import com.discount.ai.model.dto.web.AiAdminDtos;
import com.discount.ai.model.dto.web.KbSearchReq;
import com.discount.ai.model.entity.AiEtlJob;
import com.discount.ai.model.entity.AiKbChunk;
import com.discount.ai.model.entity.AiKbDocument;
import com.discount.ai.service.kb.KbService;
import com.discount.ai.web.annotation.RequirePermission;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * 知识库与 ETL 管理端接口（{@code /api/ai/kb}）。
 *
 * <p>除 {@code /health} 外全部需要登录 + 权限码：ETL 触发 {@code etl:run}，
 * 文档写操作 {@code kb:write}，读操作 {@code kb:read}。
 *
 * <p><b>ETL 服务解耦</b>：{@code KbEtlService} 由另一条工作流实现，
 * 本类<b>不</b>在编译期引用它——用 {@link ObjectProvider}&lt;Object&gt; 按 Bean 名
 * {@code kbEtlService} 查找并以反射调用 {@code runFull(Long)} / {@code runIncremental(Long)}。
 * 这样对方尚未提交时本模块仍可编译通过；对方提交后无需改动本类即可自动生效。
 */
@Slf4j
@RestController
@RequestMapping("/api/ai/kb")
@RequiredArgsConstructor
public class KbAdminController {

    /** 单页上限 */
    private static final long MAX_PAGE_SIZE = 100L;

    /** ETL 服务约定 Bean 名 */
    private static final String ETL_BEAN_NAME = "kbEtlService";

    private final KbService kbService;
    private final KbSearchService kbSearchService;
    private final ProductMapper productMapper;
    private final CacheService cacheService;

    /**
     * 向量库 JdbcTemplate（Bean 名 {@code vectorJdbcTemplate}，标了 {@code @Lazy}）。
     *
     * <p><b>必须按 Bean 名称获取</b>：容器里同时存在 {@code jdbcTemplate}（业务库 MySQL，
     * 标了 {@code @Primary}）与 {@code vectorJdbcTemplate}（向量库 PostgreSQL）。
     * 若用 {@code ObjectProvider<JdbcTemplate>} 按类型取，会拿到 {@code @Primary} 的那个，
     * 于是向量库探活实际执行在 MySQL 上，报
     * {@code bad SQL grammar [SELECT count(*) FROM vector_store]}——表现为"向量库不可用"，
     * 而真实原因是查错了库。这里改为显式 {@code @Qualifier("vectorJdbcTemplate")}。
     */
    private final ObjectProvider<JdbcTemplate> vectorJdbcTemplateProvider;

    /** Bean 名称，供 {@code getBean(name, type)} 按名解析（避免 @Primary 抢占） */
    private static final String VECTOR_JDBC_BEAN = "vectorJdbcTemplate";

    /** 用于按名称解析向量库 Bean（@Primary 会导致按类型解析拿错库） */
    private final org.springframework.context.ApplicationContext applicationContext;

    /** ETL 服务：直接按类型注入（此前用 ObjectProvider&lt;Object&gt; + 反射兜底，会因 Object 类型歧义抛 NoUniqueBeanDefinitionException） */
    private final com.discount.ai.ai.rag.KbEtlService kbEtlService;

    /** 向量维度（配置项，避免为取维度而连 PostgreSQL） */
    @Value("${app.vector.dimensions:1024}")
    private int vectorDimensions;

    @Value("${app.provider.embedding:none}")
    private String embeddingProvider;

    @Value("${app.provider.chat:deepseek}")
    private String chatProvider;

    // ------------------------------------------------------------------
    // ETL
    // ------------------------------------------------------------------

    /**
     * 触发 ETL：{@code type=FULL} 全量重建，{@code INCREMENTAL} 按水位增量。
     *
     * <p>返回被调用方法的实际结果；ETL 服务不存在时返回 A0600 +「ETL 服务未启用」，
     * 而不是 500，便于前端提示与运维判断。
     */
    @PostMapping("/etl/run")
    @RequirePermission("etl:run")
    public Result<Object> runEtl(@Valid @RequestBody AiAdminDtos.EtlRunReq req) {
        Long triggerBy = StpUtil.getLoginIdAsLong();
        String type = req.type().trim().toUpperCase();
        try {
            Object result = "FULL".equals(type)
                    ? kbEtlService.runFull(triggerBy)
                    : kbEtlService.runIncremental(triggerBy);
            log.info("ETL 触发成功 type={} triggerBy={}", type, triggerBy);
            return Result.ok(result);
        } catch (Exception e) {
            // ETL 是重操作：异常要记录细节，但对外只暴露统一错误码
            log.error("ETL 执行失败 type={} triggerBy={}: {}", type, triggerBy, e.getMessage(), e);
            return Result.fail(ResultCode.SYSTEM_ERROR, "ETL 执行失败：" + safeMessage(e));
        }
    }

    /** ETL 任务分页 */
    @GetMapping("/etl/jobs")
    @RequirePermission("etl:run")
    public Result<PageResult<AiEtlJob>> etlJobs(
            @RequestParam(defaultValue = "1") long pageNum,
            @RequestParam(defaultValue = "10") long pageSize,
            @RequestParam(required = false) String status) {
        return Result.ok(kbService.pageJobs(status, safePageNum(pageNum), safePageSize(pageSize)));
    }

    // ------------------------------------------------------------------
    // 文档
    // ------------------------------------------------------------------

    /** 文档分页 */
    @GetMapping("/documents")
    @RequirePermission("kb:read")
    public Result<PageResult<AiKbDocument>> documents(
            @RequestParam(defaultValue = "1") long pageNum,
            @RequestParam(defaultValue = "10") long pageSize,
            @RequestParam(required = false) String docType,
            @RequestParam(required = false) String keyword) {
        return Result.ok(kbService.pageDocuments(docType, keyword,
                safePageNum(pageNum), safePageSize(pageSize)));
    }

    /** 新建文档（返回文档 id）；内容变更由 ETL 负责向量化 */
    @PostMapping("/documents")
    @RequirePermission("kb:write")
    public Result<Long> createDocument(@Valid @RequestBody AiAdminDtos.KbDocumentCreateReq req) {
        Long id = kbService.saveDocument(req.title(), req.docType().toUpperCase(),
                req.content(), req.effectiveTo());
        log.info("知识文档已创建 id={} title={} by={}", id, req.title(), StpUtil.getLoginIdAsLong());
        return Result.ok(id);
    }

    /** 修改文档（version +1，content_hash 变化触发重新向量化） */
    @PutMapping("/documents/{id}")
    @RequirePermission("kb:write")
    public Result<Void> updateDocument(@PathVariable Long id,
                                       @Valid @RequestBody AiAdminDtos.KbDocumentUpdateReq req) {
        kbService.updateDocument(id, req.title(), req.content());
        log.info("知识文档已更新 id={} by={}", id, StpUtil.getLoginIdAsLong());
        return Result.ok();
    }

    /** 删除文档（级联删除分块与向量） */
    @DeleteMapping("/documents/{id}")
    @RequirePermission("kb:write")
    public Result<Void> deleteDocument(@PathVariable Long id) {
        kbService.deleteDocument(id);
        log.info("知识文档已删除 id={} by={}", id, StpUtil.getLoginIdAsLong());
        return Result.ok();
    }

    /** 文档分块列表（可追溯性） */
    @GetMapping("/documents/{id}/chunks")
    @RequirePermission("kb:read")
    public Result<List<AiKbChunk>> chunks(@PathVariable Long id) {
        return Result.ok(kbService.chunksOf(id));
    }

    /**
     * 知识库检索测试（《开发设计文档》8.2.6 第 41 条）。
     *
     * <p>管理端用它核对"某条知识到底能不能被检索到"，是排查 RAG 效果的第一入口：
     * 结果为空说明知识没进库或没召回；分数偏低说明分块/阈值需要调；
     * 出现 {@code expired=true} 的条目说明有效期过滤没生效。
     */
    @PostMapping("/search")
    @RequirePermission("kb:read")
    public Result<KbSearchService.SearchOutcome> search(@Valid @RequestBody KbSearchReq req) {
        return Result.ok(kbSearchService.search(req.getQuery(), req.getTopK(), req.getFilter(),
                req.getThreshold()));
    }

    // ------------------------------------------------------------------
    // 健康检查（公开）
    // ------------------------------------------------------------------

    /**
     * 依赖探活。公开接口（SaTokenConfig 放行），因此只暴露「能不能用」，
     * 不返回连接串、密钥等敏感信息。
     *
     * <p><b>overall 的判定原则：只有"真正不可用"才算 DOWN。</b>
     * 刻意关闭（DISABLED）与自动降级（DEGRADED）都属于"系统仍可用"：
     * <ul>
     *   <li>{@code DISABLED}：例如未配置 Embedding Provider 时关闭向量检索；</li>
     *   <li>{@code DEGRADED}：例如 Redis 不可用时降级为本地缓存——限流与幂等
     *       从"跨实例"退化为"单机"语义，但功能仍在，不该报故障。</li>
     * </ul>
     * 实测教训：不加区分时，Redis 不可用会让 {@code overall} 长期为 DOWN，
     * 运维无法从健康检查区分"服务挂了"与"降级运行"，告警会被噪声淹没。
     */
    @GetMapping("/health")
    public Result<Map<String, Object>> health() {
        boolean ragEnabled = !"none".equalsIgnoreCase(embeddingProvider);
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("mysql", probe(() -> productMapper.selectCount(null) + " 件商品"));

        // 向量库状态：RAG 未启用时明确标为「已禁用（非故障）」，
        // 否则 /health 会长期 DOWN，把"刻意关闭"误报成"服务异常"。
        if (ragEnabled) {
            report.put("pgvector", probe(this::vectorStoreSummary));
            report.put("vectorCount", probe(this::vectorCount));
            report.put("dimension", probe(() -> actualDimension()));
        } else {
            report.put("pgvector", "DISABLED: 未启用 Embedding Provider（app.provider.embedding=none）");
            report.put("vectorCount", "DISABLED");
            report.put("dimension", vectorDimensions + "（配置值）");
        }

        // 缓存：Redis 不可用但已降级 -> DEGRADED（非故障）；本地后端 -> 明确说明
        String cacheBackend = cacheService.backendName();
        boolean degraded = cacheBackend != null && cacheBackend.contains("degraded");
        if (cacheService.ping()) {
            report.put("redis", "local".equalsIgnoreCase(cacheBackend)
                    ? "DISABLED: 使用本地缓存（CACHE_TYPE=local）" : "OK");
        } else if (degraded) {
            report.put("redis", "DEGRADED: Redis 不可用，已自动降级为本地缓存"
                    + "（限流与幂等退化为单机语义，功能不受影响）");
        } else {
            report.put("redis", "DOWN: Redis 不可用且未启用降级");
        }
        report.put("cacheBackend", cacheBackend);
        report.put("embeddingProvider", embeddingProvider);
        report.put("chatProvider", chatProvider);
        report.put("ragEnabled", ragEnabled);

        // overall 只反映"真正不可用"：DOWN=故障，DISABLED/DEGRADED=刻意关闭或已自动降级
        boolean down = report.values().stream()
                .anyMatch(v -> String.valueOf(v).startsWith("DOWN"));
        report.put("overall", down ? "DOWN" : "UP");
        // 降级状态独立暴露，便于监控单独告警（而不是把整个服务标红）
        boolean anyDegraded = report.values().stream()
                .anyMatch(v -> String.valueOf(v).startsWith("DEGRADED"));
        report.put("degraded", anyDegraded);
        return Result.ok(report);
    }

    /** 向量列的真实维度：pgvector 的 atttypmod 直接就是维度（不是 atttypmod - 4） */
    private Object actualDimension() {
        JdbcTemplate vectorJdbc = vectorJdbc();
        if (vectorJdbc == null) {
            return vectorDimensions + "（未装配，展示配置值）";
        }
        Integer dim = vectorJdbc.queryForObject(
                "SELECT atttypmod FROM pg_attribute "
                        + "WHERE attrelid = 'vector_store'::regclass AND attname = 'embedding'",
                Integer.class);
        return dim == null ? vectorDimensions + "（读取失败，展示配置值）" : dim;
    }

    // ------------------------------------------------------------------
    // 内部方法
    // ------------------------------------------------------------------

    /** 向量库探活：返回向量条数与维度；未装配时明确说明而非报错 */
    private String vectorStoreSummary() {
        JdbcTemplate vectorJdbc = vectorJdbc();
        if (vectorJdbc == null) {
            return "未装配";
        }
        Long count = vectorJdbc.queryForObject("SELECT count(*) FROM vector_store", Long.class);
        Integer dim = vectorJdbc.queryForObject(
                "SELECT atttypmod FROM pg_attribute "
                        + "WHERE attrelid = 'vector_store'::regclass AND attname = 'embedding'",
                Integer.class);
        return count + " 条向量, 维度 " + dim;
    }

    /** 向量条数（单独一项，便于前端直接展示） */
    private Object vectorCount() {
        JdbcTemplate vectorJdbc = vectorJdbc();
        if (vectorJdbc == null) {
            return "未装配";
        }
        Long count = vectorJdbc.queryForObject("SELECT count(*) FROM vector_store", Long.class);
        return count == null ? 0L : count;
    }

    /**
     * 按 Bean <b>名称</b>取向量库 JdbcTemplate。
     *
     * <p>注意不能写成 {@code provider.getIfAvailable()}（无参）——那仍然是按类型解析，
     * 会命中标注了 {@code @Primary} 的业务库 JdbcTemplate。
     * 缺失或装配失败时返回 null，由调用方降级为「未装配」，绝不抛异常给调用方。
     */
    private JdbcTemplate vectorJdbc() {
        try {
            return applicationContext.getBean(VECTOR_JDBC_BEAN, JdbcTemplate.class);
        } catch (Exception e) {
            log.debug("向量库 JdbcTemplate 不可用（未装配或初始化失败）: {}", e.getMessage());
            return null;
        }
    }

    /** 探活包装：异常转「DOWN: ...」，绝不把异常抛给调用方 */
    private String probe(Supplier<?> supplier) {
        try {
            return String.valueOf(supplier.get());
        } catch (Exception e) {
            String msg = safeMessage(e);
            return "DOWN: " + (msg.length() > 120 ? msg.substring(0, 120) + "..." : msg);
        }
    }

    private String safeMessage(Throwable e) {
        String msg = e.getMessage();
        return msg == null || msg.isBlank() ? e.getClass().getSimpleName() : msg;
    }

    private long safePageNum(long pageNum) {
        return Math.max(pageNum, 1L);
    }

    private long safePageSize(long pageSize) {
        return Math.min(Math.max(pageSize, 1L), MAX_PAGE_SIZE);
    }
}
