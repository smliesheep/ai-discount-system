package com.discount.ai.web.controller;

import cn.dev33.satoken.stp.StpUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.discount.ai.common.result.PageResult;
import com.discount.ai.common.result.Result;
import com.discount.ai.dao.mapper.AiTokenUsageMapper;
import com.discount.ai.dao.mapper.AiToolInvocationLogMapper;
import com.discount.ai.dao.util.PageUtils;
import com.discount.ai.model.entity.AiTokenUsage;
import com.discount.ai.model.entity.AiToolInvocationLog;
import com.discount.ai.model.entity.Product;
import com.discount.ai.service.product.ProductService;
import com.discount.ai.web.annotation.RequirePermission;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 管理端接口（{@code /api/admin}）：商品维护与可观测性查询。
 *
 * <p>全部方法标注 {@code @RequirePermission}，权限码取自 {@code sys_permission}
 * 初始化数据（{@code product:write}、{@code observe:read}）。
 *
 * <p>可观测性查询直接读 {@code ai_tool_invocation_log} / {@code ai_token_usage}，
 * 不经 AI 模块：观测数据是运维视图，不应因 AI 链路降级而不可用。
 */
@Slf4j
@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
public class AdminController {

    /** 单页上限 */
    private static final long MAX_PAGE_SIZE = 100L;

    private final ProductService productService;
    private final AiToolInvocationLogMapper toolLogMapper;
    private final AiTokenUsageMapper tokenUsageMapper;

    // ------------------------------------------------------------------
    // 商品维护
    // ------------------------------------------------------------------

    /** 新建商品 */
    @PostMapping("/product")
    @RequirePermission("product:write")
    public Result<Long> createProduct(@RequestBody Product product) {
        Long id = productService.create(product);
        log.info("商品创建 id={} title={} by={}", id, product.getTitle(), StpUtil.getLoginIdAsLong());
        return Result.ok(id);
    }

    /** 修改商品（id 以路径参数为准，防止请求体篡改 id） */
    @PutMapping("/product/{id}")
    @RequirePermission("product:write")
    public Result<Void> updateProduct(@PathVariable Long id, @RequestBody Product product) {
        product.setId(id);
        productService.update(product);
        log.info("商品更新 id={} by={}", id, StpUtil.getLoginIdAsLong());
        return Result.ok();
    }

    /** 删除商品（逻辑删除） */
    @DeleteMapping("/product/{id}")
    @RequirePermission("product:write")
    public Result<Void> deleteProduct(@PathVariable Long id) {
        productService.delete(id);
        log.info("商品删除 id={} by={}", id, StpUtil.getLoginIdAsLong());
        return Result.ok();
    }

    // ------------------------------------------------------------------
    // 可观测性
    // ------------------------------------------------------------------

    /**
     * 工具调用日志分页。
     *
     * <p>{@code argsJson} 入库前已脱敏（见工具执行链路），此处原样返回用于排障。
     */
    @GetMapping("/observe/tool-logs")
    @RequirePermission("observe:read")
    public Result<PageResult<AiToolInvocationLog>> toolLogs(
            @RequestParam(defaultValue = "1") long pageNum,
            @RequestParam(defaultValue = "20") long pageSize,
            @RequestParam(required = false) Integer success,
            @RequestParam(required = false) String toolName,
            @RequestParam(required = false) Long userId) {

        long safePageNum = Math.max(pageNum, 1L);
        long safePageSize = Math.min(Math.max(pageSize, 1L), MAX_PAGE_SIZE);
        Page<AiToolInvocationLog> page = new Page<>(safePageNum, safePageSize);
        Page<AiToolInvocationLog> result = toolLogMapper.selectPage(page,
                new LambdaQueryWrapper<AiToolInvocationLog>()
                        .eq(success != null, AiToolInvocationLog::getSuccess, success)
                        .eq(StringUtils.hasText(toolName), AiToolInvocationLog::getToolName,
                                toolName == null ? null : toolName.trim())
                        .eq(userId != null, AiToolInvocationLog::getUserId, userId)
                        .orderByDesc(AiToolInvocationLog::getId));
        return Result.ok(PageUtils.toResult(result));
    }

    /**
     * token 用量：按「日期 + 模型 + 场景」聚合（对齐设计文档
     * {@code [{date,model,scene,totalTokens,cost}]}）。
     *
     * <p>用代码聚合而不是自定义 SQL：数据量受 {@code usage_date} 过滤后很小，
     * 且能避免在 web 层引入新的 Mapper XML 文件（本模块只允许新增 Java 文件）。
     *
     * @param from  起始日期（含），格式 {@code yyyy-MM-dd}
     * @param to    结束日期（含），格式 {@code yyyy-MM-dd}
     * @param userId 可选，限定某个用户
     */
    @GetMapping("/observe/token-usage")
    @RequirePermission("observe:read")
    public Result<List<Map<String, Object>>> tokenUsage(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) Long userId) {

        Page<AiTokenUsage> page = new Page<>(1, MAX_PAGE_SIZE, false);
        List<AiTokenUsage> rows = tokenUsageMapper.selectPage(page,
                new LambdaQueryWrapper<AiTokenUsage>()
                        .ge(AiTokenUsage::getUsageDate, from)
                        .le(AiTokenUsage::getUsageDate, to)
                        .eq(userId != null, AiTokenUsage::getUserId, userId)
                        .orderByAsc(AiTokenUsage::getUsageDate)
                        .orderByAsc(AiTokenUsage::getModel)).getRecords();

        // key = usageDate|model|scene，保持插入顺序便于前端直接展示
        Map<String, Map<String, Object>> aggregated = new LinkedHashMap<>();
        for (AiTokenUsage row : rows) {
            String date = row.getUsageDate() == null ? "" : row.getUsageDate().toString();
            String model = row.getModel() == null ? "-" : row.getModel();
            String scene = row.getScene() == null ? "-" : row.getScene();
            String key = date + "|" + model + "|" + scene;

            Map<String, Object> bucket = aggregated.computeIfAbsent(key, k -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("date", date);
                m.put("model", model);
                m.put("scene", scene);
                m.put("totalTokens", 0L);
                m.put("promptTokens", 0L);
                m.put("completionTokens", 0L);
                m.put("cost", BigDecimal.ZERO);
                m.put("calls", 0L);
                return m;
            });
            bucket.put("totalTokens", (Long) bucket.get("totalTokens") + nz(row.getTotalTokens()));
            bucket.put("promptTokens", (Long) bucket.get("promptTokens") + nz(row.getPromptTokens()));
            bucket.put("completionTokens", (Long) bucket.get("completionTokens") + nz(row.getCompletionTokens()));
            bucket.put("cost", ((BigDecimal) bucket.get("cost")).add(
                    row.getCostEstimate() == null ? BigDecimal.ZERO : row.getCostEstimate()));
            bucket.put("calls", (Long) bucket.get("calls") + 1L);
        }
        return Result.ok(new ArrayList<>(aggregated.values()));
    }

    private long nz(Integer value) {
        return value == null ? 0L : value.longValue();
    }
}
