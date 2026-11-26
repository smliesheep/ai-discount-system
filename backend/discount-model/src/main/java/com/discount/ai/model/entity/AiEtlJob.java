package com.discount.ai.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/** ETL 任务记录 ai_etl_job（水位与监控数据源） */
@Data
@TableName("ai_etl_job")
public class AiEtlJob implements Serializable {

    @TableId(type = IdType.AUTO)
    private Long id;
    /** FULL / INCREMENTAL / MANUAL_UPLOAD */
    private String jobType;
    private Long triggerBy;
    /** RUNNING / SUCCESS / FAILED */
    private String status;
    private LocalDateTime watermarkFrom;
    private LocalDateTime watermarkTo;
    private Integer docTotal;
    private Integer docInserted;
    private Integer docUpdated;
    private Integer chunkTotal;
    private String errorMsg;
    private LocalDateTime startTime;
    private LocalDateTime endTime;
    private Long durationMs;
}
