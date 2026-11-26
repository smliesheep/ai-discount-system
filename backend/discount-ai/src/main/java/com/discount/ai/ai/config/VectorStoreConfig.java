package com.discount.ai.ai.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.pgvector.PgVectorStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;

/**
 * 向量库装配（PostgreSQL + pgvector）。
 *
 * <p><b>条件装配</b>：{@code @ConditionalOnBean(EmbeddingModel.class)}。
 * 若未配置任何 Embedding Provider（如只有 DeepSeek Key），
 * 本配置整体不生效，应用仍可正常启动——知识库文档仍可入库管理，
 * 只是向量索引不可用（/api/ai/kb/health 会报告 向量库=未装配）。
 * 这比"缺少一个外部 Key 就启动失败"更符合可用性要求。
 *
 * <p><b>关键点 1 —— 双数据源陷阱</b>：必须使用 {@code vectorDataSource}（PostgreSQL），
 * 而不是业务库（MySQL）。否则 pgvector 的 SQL 会打到 MySQL 上，
 * 启动或检索时报 {@code relation "vector_store" does not exist}。
 *
 * <p><b>关键点 2 —— 表结构由脚本管理</b>：表与 HNSW 索引由 {@code sql/pgvector-init.sql} 创建，
 * 这里 {@code initializeSchema(false)}。
 *
 * <p><b>关键点 3 —— Bean 名不能叫 vectorStore</b>：Spring AI 的
 * {@code PgVectorStoreAutoConfiguration} 已注册名为 {@code vectorStore} 的 Bean，
 * 同名会因 {@code allow-bean-definition-overriding=false} 直接启动失败。
 *
 * <p>注：Spring AI 1.0.1 实际类名是 {@code PgVectorStore}（小写 g）。
 */
@Slf4j
@Configuration
@ConditionalOnBean(EmbeddingModel.class)
public class VectorStoreConfig {

    @Bean
    @Primary
    public VectorStore pgVectorStore(@Qualifier("vectorDataSource") DataSource vectorDataSource,
                                     EmbeddingModel embeddingModel,
                                     AiProperties props) {
        int dimensions = props.getRag().getDimensions() > 0 ? props.getRag().getDimensions() : 1024;
        log.info("向量库装配: PgVectorStore(table=vector_store, dimensions={}, index=HNSW, distance=COSINE)",
                dimensions);
        return PgVectorStore.builder(new JdbcTemplate(vectorDataSource), embeddingModel)
                .vectorTableName("vector_store")
                .dimensions(dimensions)
                .distanceType(PgVectorStore.PgDistanceType.COSINE_DISTANCE)
                .indexType(PgVectorStore.PgIndexType.HNSW)
                .initializeSchema(false)
                .maxDocumentBatchSize(100)
                .vectorTableValidationsEnabled(true)
                .build();
    }
}
