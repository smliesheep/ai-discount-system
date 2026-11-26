package com.discount.ai.dao.config;

import com.zaxxer.hikari.HikariDataSource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;

/**
 * 数据源装配：业务主库（MySQL）+ 向量库（PostgreSQL）。
 *
 * <p><b>为什么必须显式声明主数据源</b>：
 * 系统中存在两个 {@link DataSource}（业务库与向量库）。一旦容器里出现两个 DataSource Bean，
 * Spring Boot 的 {@code DataSourceAutoConfiguration} 就会因 {@code @ConditionalOnMissingBean}
 * 而放弃注册 {@code spring.datasource} 对应的那个，MyBatis-Plus 便可能在两个候选里
 * 选中向量库（PostgreSQL）并写入业务 SQL，最终报
 * {@code PSQLException: 关系 "sys_user" 不存在}——启动后立即崩溃。
 *
 * <p>这与《开发设计文档》6.4.2 提示的"双数据源陷阱"是同一个问题的两个方向：
 * 文档提醒"别让 pgvector 用上 MySQL"，这里提醒"别让业务库用上 PostgreSQL"。
 * 解决办法都是：<b>显式声明，并用 {@code @Primary} 消除歧义</b>。
 */
@Slf4j
@Configuration
public class DataSourceConfig {

    /** 业务主库连接参数（绑定 spring.datasource.*） */
    @Bean
    @Primary
    @ConfigurationProperties("spring.datasource")
    public DataSourceProperties dataSourceProperties() {
        return new DataSourceProperties();
    }

    /** 业务主库（MySQL）：标注 {@code @Primary}，MyBatis-Plus 与 JdbcTemplate 默认走它 */
    @Bean(name = "dataSource")
    @Primary
    @ConfigurationProperties("spring.datasource.hikari")
    public HikariDataSource dataSource(DataSourceProperties properties) {
        HikariDataSource ds = properties.initializeDataSourceBuilder()
                .type(HikariDataSource.class)
                .build();
        log.info("业务主数据源(MySQL)已装配: {}", properties.getUrl());
        return ds;
    }

    /** 业务库 JdbcTemplate（供需要原生 SQL 的场景使用） */
    @Bean
    @Primary
    public JdbcTemplate jdbcTemplate(@Qualifier("dataSource") DataSource dataSource) {
        return new JdbcTemplate(dataSource);
    }

    @Bean
    @Lazy
    public JdbcTemplate vectorJdbcTemplate(@Qualifier("vectorDataSource") DataSource vectorDataSource) {
        return new JdbcTemplate(vectorDataSource);
    }
}
