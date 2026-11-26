package com.discount.ai.dao;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.discount.ai.dao.mapper.ProductMapper;
import com.discount.ai.model.entity.Product;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestExecutionListeners;
import org.springframework.test.context.support.DependencyInjectionTestExecutionListener;
import org.springframework.test.context.support.DirtiesContextBeforeModesTestExecutionListener;
import org.springframework.test.context.support.DirtiesContextTestExecutionListener;
import org.springframework.test.context.transaction.TransactionalTestExecutionListener;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 持久层集成测试（对应矩阵 S6-3，文档 10.1 D-集成）。
 *
 * <p><b>为什么不用 Testcontainers</b>：本机已有可用的 MySQL 8（Docker 守护进程未运行），
 * 而这类测试要验证的正是"真实 MySQL 上的分页 SQL、逻辑删除与条件更新语句"，
 * 用真实实例比容器更贴近生产。代价是需要显式配置连接参数。
 *
 * <p><b>为什么不会污染数据</b>：类级 {@code @Transactional} 让 Spring 在测试方法结束后
 * 回滚所有变更，因此这里的插入/更新/删除都不会留在 ai_shop 库里。
 * 断言的分页与逻辑删除针对的是已存在的生产数据（只读），不受回滚影响。
 *
 * <p>运行前提：本机 MySQL 可连、`ai_shop` 库已按 `sql/schema-mysql.sql` 初始化。
 * 若未就绪，本测试会失败并明确报连接错误——这是有意的，避免"跳过即通过"的假绿。
 */
@SpringBootTest(
        classes = ProductMapperIT.TestApp.class,
        properties = {
                "spring.datasource.url=jdbc:mysql://localhost:3306/ai_shop?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true&useSSL=false",
                "spring.datasource.username=root",
                "spring.datasource.password=123456",
                "spring.datasource.driver-class-name=com.mysql.cj.jdbc.Driver",
                // 只测持久层，不需要 Web / Redis / AI
                "spring.main.web-application-type=none",
                "mybatis-plus.global-config.db-config.logic-delete-field=deleted",
                "mybatis-plus.global-config.db-config.logic-delete-value=1",
                "mybatis-plus.global-config.db-config.logic-not-delete-value=0"
        })
@Transactional
@TestExecutionListeners(
        // 显式指定监听器，避免 Spring Boot 默认注册的 Mockito 相关监听器。
        // 原因：Mockito 的 ResetMocksTestExecutionListener 会触发 byte-buddy 运行时字节码生成，
        // 在本机受限环境下初始化失败（IllegalStateException: Could not initialize plugin: MockMaker），
        // 与本测试要验证的内容无关。本测试不使用任何 mock，因此可以安全移除这些监听器。
        listeners = {
                DirtiesContextBeforeModesTestExecutionListener.class,
                DependencyInjectionTestExecutionListener.class,
                DirtiesContextTestExecutionListener.class,
                TransactionalTestExecutionListener.class
        },
        mergeMode = TestExecutionListeners.MergeMode.REPLACE_DEFAULTS)
class ProductMapperIT {

    /** 最小测试上下文：只装载数据源 + MyBatis-Plus + 分页插件 */
    @SpringBootApplication(exclude = DataSourceAutoConfiguration.class)
    @org.mybatis.spring.annotation.MapperScan("com.discount.ai.dao.mapper")
    static class TestApp {
    }

    @Autowired
    private ProductMapper productMapper;

    /** 用于绕过逻辑删除做物理校验 */
    @Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;

    // ========================================================================
    // 分页
    // ========================================================================

    @Test
    @DisplayName("分页：total 与真实行数一致，且每页条数受 pageSize 约束")
    void paginationTotalMatchesRealCount() {
        long realCount = productMapper.selectCount(null);
        assertTrue(realCount > 0, "ai_shop 应有初始化商品数据（请先执行 sql/data-init.sql）");

        Page<Product> page1 = productMapper.selectPage(new Page<>(1, 3), null);
        assertEquals(realCount, page1.getTotal(), "分页 total 必须等于真实行数");
        assertEquals(3, page1.getRecords().size(), "首页应返回 pageSize 条");
        assertEquals(1, page1.getCurrent());

        // 第二页应与第一页无重叠（验证确实是数据库分页而非内存分页）
        Page<Product> page2 = productMapper.selectPage(new Page<>(2, 3), null);
        assertTrue(page2.getRecords().stream().noneMatch(
                        p2 -> page1.getRecords().stream().anyMatch(p1 -> p1.getId().equals(p2.getId()))),
                "不同页之间不应出现重复记录");
    }

    // ========================================================================
    // 逻辑删除
    // ========================================================================

    @Test
    @DisplayName("逻辑删除：删除后按 id 查不到，但物理行仍在（deleted=1）")
    void logicalDeleteHidesRow() {
        Product p = newProduct("逻辑删除测试商品");
        productMapper.insert(p);
        Long id = p.getId();
        assertNotNull(id);

        // 删除前可见
        assertNotNull(productMapper.selectById(id));

        productMapper.deleteById(id);

        // 删除后（MyBatis-Plus 自动追加 deleted=0 条件）应查不到
        assertNull(productMapper.selectById(id), "逻辑删除后应查询不到该记录");

        // 物理行仍在：必须用原生 SQL 绕过逻辑删除。
        // 注意不能用 productMapper.selectCount(Wrappers...eq("deleted", 1))——
        // @TableLogic 会给所有查询追加 deleted=0，那样的查询恒为 0，
        // 反而会让人误判"行被物理删除了"。
        Integer physicalDeleted = jdbcTemplate.queryForObject(
                "SELECT deleted FROM product WHERE id = ?", Integer.class, id);
        assertEquals(1, physicalDeleted, "逻辑删除只应置位 deleted=1，不应物理删除");
    }

    // ========================================================================
    // 条件更新防超卖（并发正确性）
    // ========================================================================

    @Test
    @DisplayName("扣库存：库存充足时成功且精确扣减")
    void deductStockSucceedsWhenEnough() {
        Product p = newProduct("扣库存成功测试");
        p.setStock(10);
        productMapper.insert(p);

        int affected = productMapper.deductStock(p.getId(), 3);

        assertEquals(1, affected, "库存充足应影响 1 行");
        assertEquals(7, productMapper.selectById(p.getId()).getStock(), "应精确扣减 3");
    }

    @Test
    @DisplayName("扣库存：库存不足时影响 0 行（不会扣成负数）")
    void deductStockFailsWhenNotEnough() {
        Product p = newProduct("扣库存不足测试");
        p.setStock(2);
        productMapper.insert(p);

        int affected = productMapper.deductStock(p.getId(), 5);

        assertEquals(0, affected, "库存不足必须影响 0 行，调用方据此判失败");
        assertEquals(2, productMapper.selectById(p.getId()).getStock(), "库存不应被改动");
    }

    @Test
    @DisplayName("扣库存：正好等于库存时允许扣完（边界）")
    void deductStockExactlyAtStock() {
        Product p = newProduct("扣库存边界测试");
        p.setStock(5);
        productMapper.insert(p);

        assertEquals(1, productMapper.deductStock(p.getId(), 5));
        assertEquals(0, productMapper.selectById(p.getId()).getStock());
        // 已为 0 再扣必须失败
        assertEquals(0, productMapper.deductStock(p.getId(), 1), "库存为 0 时再扣应失败");
    }

    @Test
    @DisplayName("回补库存：restoreStock 精确加回")
    void restoreStockAddsBack() {
        Product p = newProduct("回补库存测试");
        p.setStock(0);
        productMapper.insert(p);

        assertEquals(1, productMapper.restoreStock(p.getId(), 4));
        assertEquals(4, productMapper.selectById(p.getId()).getStock());
    }

    // ========================================================================
    // 辅助
    // ========================================================================

    /** 构造仅满足非空约束的测试商品；类级事务会在测试后回滚，不会留下数据 */
    private Product newProduct(String title) {
        Product p = new Product();
        p.setCategoryId(1L);
        p.setTitle(title);
        p.setBrand("测试品牌");
        p.setOrigin("中国");
        p.setPrice(new BigDecimal("9.90"));
        p.setStock(100);
        p.setSales(0);
        p.setStatus(1);
        return p;
    }
}
