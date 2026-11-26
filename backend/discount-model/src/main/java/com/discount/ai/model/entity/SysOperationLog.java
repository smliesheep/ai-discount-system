package com.discount.ai.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/** 操作日志 sys_operation_log（只增不改，无逻辑删除） */
@Data
@TableName("sys_operation_log")
public class SysOperationLog implements Serializable {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private String module;
    private String operation;
    private String method;
    private String requestUri;
    private String params;
    private String ip;
    private Integer durationMs;
    private Integer success;
    private String errorMsg;
    private LocalDateTime createTime;
}
