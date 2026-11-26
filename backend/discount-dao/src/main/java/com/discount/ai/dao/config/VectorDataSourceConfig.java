package com.discount.ai.dao.config;

import com.zaxxer.hikari.HikariDataSource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.jdbc.DataSourceBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;

import javax.sql.DataSource;

/**
 * 向量库数据源（PostgreSQL + pgvector）。
 *
 * <p><b>关键设计（见《开发设计文档》6.4.2）</b>：本系统业务库是 MySQL，
 * 但 Spring AI 的向量库需要 PostgreSQL 连接。如果直接复用业务库的 {@code DataSource}，
 * 它会在 MySQL 上执行 pgvector 的 SQL，启动或检索即报
 * {@code relation "vector_store" does not exist}。
 *
 * <p>因此这里显式构造一个独立 DataSource，仅供向量库使用。
 * 该 Bean <b>不</b>标注 {@code @Primary}，不会干扰业务主库。
 *
 * <p>标注 {@code @Lazy}：未配置 Embedding Provider（RAG 降级关闭）时，
 * 避免启动阶段就建立 PG 连接、把"缺少 AI Key"放大成"数据库连不上"的噪声。
 */
@Slf4j
@Configuration
public class VectorDataSourceConfig {

    @Bean(name = "vectorDataSource")
    @Lazy
    @ConfigurationProperties(prefix = "app.vector.datasource")
    public DataSource vectorDataSource() {
        HikariDataSource ds = DataSourceBuilder.create()
                .type(HikariDataSource.class)
                .build();
        log.info("向量库数据源(PostgreSQL/pgvector)已装配");
        return ds;
    }
}
