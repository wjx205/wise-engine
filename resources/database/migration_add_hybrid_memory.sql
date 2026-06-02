-- ============================================
-- Hybrid Memory System Migration
-- Long-term Memory (Mem0-style Semantic Retrieval)
-- Run against: PostgreSQL with pgvector extension
-- ============================================

CREATE TABLE IF NOT EXISTS t_memory_record (
    id              VARCHAR(20)  NOT NULL PRIMARY KEY,
    user_id         VARCHAR(20)  NOT NULL,
    content         TEXT         NOT NULL,
    source_msg_id   VARCHAR(20),
    embedding       vector(1536),
    memory_type     VARCHAR(16)  DEFAULT 'fact',
    importance      REAL         DEFAULT 0.5,
    created_at      TIMESTAMP    DEFAULT CURRENT_TIMESTAMP,
    update_time     TIMESTAMP    DEFAULT CURRENT_TIMESTAMP,
    deleted         SMALLINT     DEFAULT 0
);

CREATE INDEX IF NOT EXISTS idx_memory_user ON t_memory_record(user_id);
CREATE INDEX IF NOT EXISTS idx_memory_type ON t_memory_record(memory_type);
CREATE INDEX IF NOT EXISTS idx_memory_embedding ON t_memory_record USING hnsw (embedding vector_cosine_ops);

COMMENT ON TABLE t_memory_record IS '长期记忆表 - 基于 Mem0 思路的混合记忆系统';
COMMENT ON COLUMN t_memory_record.id IS '主键';
COMMENT ON COLUMN t_memory_record.user_id IS '用户ID';
COMMENT ON COLUMN t_memory_record.content IS '记忆内容摘要 — 从对话中提取的关键事实/偏好/知识';
COMMENT ON COLUMN t_memory_record.source_msg_id IS '来源消息ID';
COMMENT ON COLUMN t_memory_record.embedding IS '记忆向量(1536维)，用于语义相似度检索';
COMMENT ON COLUMN t_memory_record.memory_type IS '记忆类型: fact(事实)/preference(偏好)/knowledge(知识)';
COMMENT ON COLUMN t_memory_record.importance IS '重要性评分(0-1)，多信号融合: 显式标记/强调语气/重复次数/具体性';
COMMENT ON COLUMN t_memory_record.created_at IS '创建时间';
COMMENT ON COLUMN t_memory_record.update_time IS '更新时间';
COMMENT ON COLUMN t_memory_record.deleted IS '是否删除 0：正常 1：删除';
