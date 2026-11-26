package com.discount.ai.service.kb;

import com.discount.ai.common.result.PageResult;
import com.discount.ai.model.entity.AiEtlJob;
import com.discount.ai.model.entity.AiKbDocument;
import com.discount.ai.model.entity.AiKbChunk;

import java.util.List;

/**
 * 知识库服务：文档管理与检索测试。
 */
public interface KbService {

    PageResult<AiKbDocument> pageDocuments(String docType, String keyword, long pageNum, long pageSize);

    /** 人工上传文档（内容存 ai_kb_document，随后由 ETL 向量化） */
    Long saveDocument(String title, String docType, String content, java.time.LocalDateTime effectiveTo);

    /** 更新文档内容：version +1，content_hash 变化后会触发重新向量化 */
    void updateDocument(Long id, String title, String content);

    /** 删除文档：级联删除分块与向量 */
    void deleteDocument(Long id);

    List<AiKbChunk> chunksOf(Long documentId);

    PageResult<AiEtlJob> pageJobs(String status, long pageNum, long pageSize);

    /** 待向量化（PENDING 或内容变化）的文档 */
    List<AiKbDocument> pendingDocuments();
}
