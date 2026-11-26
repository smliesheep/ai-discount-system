package com.discount.ai.model.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/** 文件记录 ai_file_record（PDF 生成与资源下载） */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("ai_file_record")
public class AiFileRecord extends BaseEntity {

    private Long userId;
    private Long sessionId;
    /** PDF / IMAGE / ARCHIVE / OTHER */
    private String fileType;
    /** GENERATED（PDF生成）/ DOWNLOADED（资源下载） */
    private String source;
    private String originalName;
    /** 服务器相对路径（沙箱目录内） */
    private String storagePath;
    /** 受控下载 URL（带签名） */
    private String accessUrl;
    private Long fileSize;
    private String contentHash;
    private LocalDateTime expireAt;
}
