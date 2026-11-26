-- ============================================================================
-- AI 智能电商优惠系统 - PGvector 向量库初始化脚本
-- 对应《开发设计文档》第 6.3 节
-- 执行：psql -U postgres -d ai_shop_vector -f sql/pgvector-init.sql
-- ============================================================================

CREATE EXTENSION IF NOT EXISTS vector;
CREATE EXTENSION IF NOT EXISTS "uuid-ossp";

-- ---------------------------------------------------------------------------
-- 向量表
-- 维度必须与 Embedding 模型输出维度一致：text-embedding-v3 -> 1024
-- 若更换模型或维度，必须 DROP TABLE 后全量重建 ETL，否则插入报维度不匹配
-- ---------------------------------------------------------------------------
DROP TABLE IF EXISTS vector_store;

CREATE TABLE vector_store (
    id        UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    content   TEXT NOT NULL,
    metadata  JSONB,
    embedding VECTOR(1024)
);

-- HNSW 索引（检索性能核心；余弦距离）
CREATE INDEX idx_vector_store_embedding
    ON vector_store USING hnsw (embedding vector_cosine_ops)
    WITH (m = 16, ef_construction = 64);

-- 元信息过滤加速
CREATE INDEX idx_vector_store_metadata
    ON vector_store USING gin (metadata jsonb_path_ops);

-- 溯源与版本清理：按 docKey / version 删除旧向量
CREATE INDEX idx_vector_store_dockey
    ON vector_store (((metadata ->> 'docKey')));

CREATE INDEX idx_vector_store_version
    ON vector_store (((metadata ->> 'version')));

-- ---------------------------------------------------------------------------
-- 验证
--   SELECT extversion FROM pg_extension WHERE extname = 'vector';
--   SELECT count(*) FROM vector_store;
--   SELECT atttypmod - 4 AS dim FROM pg_attribute
--     WHERE attrelid = 'vector_store'::regclass AND attname = 'embedding';
-- ---------------------------------------------------------------------------
