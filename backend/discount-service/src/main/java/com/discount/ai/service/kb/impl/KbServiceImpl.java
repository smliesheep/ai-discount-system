package com.discount.ai.service.kb.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.discount.ai.common.exception.BizException;
import com.discount.ai.common.result.PageResult;
import com.discount.ai.common.result.ResultCode;
import com.discount.ai.common.util.HashUtils;
import com.discount.ai.dao.mapper.AiEtlJobMapper;
import com.discount.ai.dao.mapper.AiKbChunkMapper;
import com.discount.ai.dao.mapper.AiKbDocumentMapper;
import com.discount.ai.dao.util.PageUtils;
import com.discount.ai.model.entity.AiEtlJob;
import com.discount.ai.model.entity.AiKbChunk;
import com.discount.ai.model.entity.AiKbDocument;
import com.discount.ai.service.kb.KbService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 知识库文档管理实现。
 *
 * <p><b>责任边界</b>：本类只管 MySQL 侧的文档与分块元数据；
 * 「把文档变成向量」由 {@code KbEtlService} 负责。这样拆分的理由是：
 * 向量化依赖外部 Embedding 服务（可能不可用），而文档管理必须始终可用——
 * 用户上传的资料不能因为 Embedding 服务挂掉就丢失。
 *
 * <p><b>幂等约定</b>：文档内容变化时 {@code version + 1} 且重算 {@code content_hash}；
 * ETL 只在 {@code content_hash} 变化时才重建向量（见矩阵 S3-2）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KbServiceImpl implements KbService {

    private final AiKbDocumentMapper documentMapper;
    private final AiKbChunkMapper chunkMapper;
    private final AiEtlJobMapper jobMapper;

    @Override
    public PageResult<AiKbDocument> pageDocuments(String docType, String keyword, long pageNum, long pageSize) {
        Page<AiKbDocument> page = new Page<>(pageNum, Math.min(pageSize, 100));
        var wrapper = Wrappers.<AiKbDocument>lambdaQuery()
                .eq(docType != null && !docType.isBlank(), AiKbDocument::getDocType, docType)
                .and(keyword != null && !keyword.isBlank(), w -> w
                        .like(AiKbDocument::getTitle, keyword)
                        .or().like(AiKbDocument::getContent, keyword))
                .orderByDesc(AiKbDocument::getUpdateTime);
        return PageUtils.toResult(documentMapper.selectPage(page, wrapper));
    }

    @Override
    @Transactional
    public Long saveDocument(String title, String docType, String content, LocalDateTime effectiveTo) {
        if (title == null || title.isBlank()) {
            throw new BizException(ResultCode.PARAM_INVALID, "标题不能为空");
        }
        if (content == null || content.isBlank()) {
            throw new BizException(ResultCode.PARAM_INVALID, "内容不能为空");
        }
        String type = (docType == null || docType.isBlank()) ? "MANUAL" : docType;
        String docKey = "manual:" + System.currentTimeMillis() + ":" + HashUtils.shortHash(title);

        AiKbDocument doc = new AiKbDocument();
        doc.setDocKey(docKey);
        doc.setTitle(title);
        doc.setDocType(type);
        doc.setSourceType("MANUAL");
        doc.setContent(content);
        doc.setVersion(1);
        doc.setContentHash(HashUtils.sha256(content));
        doc.setChunkCount(0);
        doc.setEmbedStatus("PENDING");
        doc.setEffectiveTo(effectiveTo);
        documentMapper.insert(doc);
        log.info("知识库文档已保存 id={} docKey={} type={}", doc.getId(), docKey, type);
        return doc.getId();
    }

    @Override
    @Transactional
    public void updateDocument(Long id, String title, String content) {
        AiKbDocument doc = documentMapper.selectById(id);
        if (doc == null) {
            throw BizException.notFound();
        }
        if (content != null && !content.isBlank()) {
            String newHash = HashUtils.sha256(content);
            // 内容真的变了才升版本，避免无意义的向量重建
            if (!newHash.equals(doc.getContentHash())) {
                doc.setContent(content);
                doc.setContentHash(newHash);
                doc.setVersion((doc.getVersion() == null ? 1 : doc.getVersion()) + 1);
                doc.setEmbedStatus("PENDING");
            }
        }
        if (title != null && !title.isBlank()) {
            doc.setTitle(title);
        }
        documentMapper.updateById(doc);
        log.info("知识库文档已更新 id={} version={} embedStatus={}", id, doc.getVersion(), doc.getEmbedStatus());
    }

    @Override
    @Transactional
    public void deleteDocument(Long id) {
        AiKbDocument doc = documentMapper.selectById(id);
        if (doc == null) {
            throw BizException.notFound();
        }
        // 分块元数据删除；向量删除由 ETL 侧按 docKey 清理，避免此处依赖向量库可用性
        chunkMapper.delete(Wrappers.<AiKbChunk>lambdaQuery().eq(AiKbChunk::getDocumentId, id));
        documentMapper.deleteById(id);
        log.info("知识库文档已删除 id={} docKey={}（向量将由下次 ETL 清理）", id, doc.getDocKey());
    }

    @Override
    public List<AiKbChunk> chunksOf(Long documentId) {
        return chunkMapper.selectList(Wrappers.<AiKbChunk>lambdaQuery()
                .eq(AiKbChunk::getDocumentId, documentId)
                .orderByAsc(AiKbChunk::getChunkIndex));
    }

    @Override
    public PageResult<AiEtlJob> pageJobs(String status, long pageNum, long pageSize) {
        Page<AiEtlJob> page = new Page<>(pageNum, Math.min(pageSize, 100));
        var wrapper = Wrappers.<AiEtlJob>lambdaQuery()
                .eq(status != null && !status.isBlank(), AiEtlJob::getStatus, status)
                .orderByDesc(AiEtlJob::getStartTime);
        return PageUtils.toResult(jobMapper.selectPage(page, wrapper));
    }

    @Override
    public List<AiKbDocument> pendingDocuments() {
        return documentMapper.selectList(Wrappers.<AiKbDocument>lambdaQuery()
                .ne(AiKbDocument::getEmbedStatus, "SUCCESS")
                .orderByAsc(AiKbDocument::getId));
    }
}
