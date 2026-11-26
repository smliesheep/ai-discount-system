package com.discount.ai.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/** 知识分块 ai_kb_chunk（可追溯性用） */
@Data
@TableName("ai_kb_chunk")
public class AiKbChunk implements Serializable {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long documentId;
    private Integer chunkIndex;
    private String content;
    private Integer tokenCount;
    /** vector_store 中的 id，便于删除同步 */
    private String vectorId;
    /** 元信息标注快照 JSON */
    private String metadata;
    private LocalDateTime createTime;
}
