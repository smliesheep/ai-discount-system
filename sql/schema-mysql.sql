-- ============================================================================
-- AI 智能电商优惠系统 - MySQL 业务库建表脚本
-- 对应《开发设计文档》第 6.2 节
-- 执行：mysql -uroot -p ai_shop < sql/schema-mysql.sql
-- 说明：脚本幂等，重复执行会重建表结构（先 DROP）
-- ============================================================================

SET NAMES utf8mb4;
SET FOREIGN_KEY_CHECKS = 0;

-- ---------------------------------------------------------------------------
-- 6.2.1 用户与权限
-- ---------------------------------------------------------------------------

DROP TABLE IF EXISTS `sys_user`;
CREATE TABLE `sys_user` (
  `id`           BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
  `username`     VARCHAR(64)  NOT NULL COMMENT '登录名',
  `password`     VARCHAR(128) NOT NULL COMMENT 'BCrypt 密文',
  `nickname`     VARCHAR(64)  DEFAULT NULL,
  `phone`        VARCHAR(20)  DEFAULT NULL COMMENT '展示时应用层脱敏',
  `email`        VARCHAR(128) DEFAULT NULL,
  `avatar_url`   VARCHAR(512) DEFAULT NULL,
  `role_code`    VARCHAR(32)  NOT NULL DEFAULT 'USER' COMMENT 'USER/ADMIN',
  `status`       TINYINT      NOT NULL DEFAULT 1 COMMENT '1正常 0禁用',
  `create_time`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `deleted`      TINYINT      NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_username` (`username`),
  KEY `idx_role` (`role_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户表';

DROP TABLE IF EXISTS `sys_permission`;
CREATE TABLE `sys_permission` (
  `id`          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `role_code`   VARCHAR(32) NOT NULL COMMENT '角色',
  `perm_code`   VARCHAR(64) NOT NULL COMMENT '权限码，如 kb:write',
  `create_time` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_role_perm` (`role_code`, `perm_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='角色权限（AOP 校验数据源）';

DROP TABLE IF EXISTS `sys_operation_log`;
CREATE TABLE `sys_operation_log` (
  `id`           BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `user_id`      BIGINT UNSIGNED DEFAULT NULL,
  `module`       VARCHAR(64)  NOT NULL COMMENT '模块',
  `operation`    VARCHAR(128) NOT NULL COMMENT '操作描述',
  `method`       VARCHAR(255) DEFAULT NULL COMMENT '类#方法',
  `request_uri`  VARCHAR(512) DEFAULT NULL,
  `params`       TEXT         DEFAULT NULL COMMENT '入参（脱敏后）',
  `ip`           VARCHAR(64)  DEFAULT NULL,
  `duration_ms`  INT          DEFAULT NULL,
  `success`      TINYINT      NOT NULL DEFAULT 1,
  `error_msg`    VARCHAR(1024) DEFAULT NULL,
  `create_time`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_user_time` (`user_id`, `create_time`),
  KEY `idx_module` (`module`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='操作日志';

-- ---------------------------------------------------------------------------
-- 6.2.2 商品与类目
-- ---------------------------------------------------------------------------

DROP TABLE IF EXISTS `product_category`;
CREATE TABLE `product_category` (
  `id`          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `parent_id`   BIGINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '0 为顶级',
  `name`        VARCHAR(64)  NOT NULL,
  `sort_no`     INT          NOT NULL DEFAULT 0,
  `create_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `deleted`     TINYINT      NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`),
  KEY `idx_parent` (`parent_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='商品类目';

DROP TABLE IF EXISTS `product`;
CREATE TABLE `product` (
  `id`          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `category_id` BIGINT UNSIGNED NOT NULL,
  `title`       VARCHAR(255) NOT NULL,
  `brand`       VARCHAR(64)  DEFAULT NULL,
  `origin`      VARCHAR(32)  DEFAULT NULL COMMENT '产地：中国/日本/法国…',
  `description` TEXT         DEFAULT NULL,
  `image_url`   VARCHAR(512) DEFAULT NULL,
  `price`       DECIMAL(10,2) NOT NULL COMMENT '划线价/原价',
  `stock`       INT          NOT NULL DEFAULT 0,
  `sales`       INT          NOT NULL DEFAULT 0,
  `status`      TINYINT      NOT NULL DEFAULT 1 COMMENT '1上架 0下架',
  `tags`        VARCHAR(255) DEFAULT NULL COMMENT '逗号分隔标签，供检索标注',
  `spec_json`   JSON         DEFAULT NULL COMMENT '规格属性',
  `create_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `deleted`     TINYINT      NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`),
  KEY `idx_category_status` (`category_id`, `status`),
  KEY `idx_price` (`price`),
  KEY `idx_brand` (`brand`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='商品表';

-- ---------------------------------------------------------------------------
-- 6.2.3 优惠与券
-- ---------------------------------------------------------------------------

DROP TABLE IF EXISTS `promotion_rule`;
CREATE TABLE `promotion_rule` (
  `id`             BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `name`           VARCHAR(128) NOT NULL COMMENT '规则名，如 满300减50',
  `type`           VARCHAR(32)  NOT NULL COMMENT 'FULL_REDUCE/DISCOUNT/CASH/NEW_USER',
  `threshold`      DECIMAL(10,2) NOT NULL DEFAULT 0 COMMENT '门槛金额',
  `discount_value` DECIMAL(10,2) NOT NULL DEFAULT 0 COMMENT '减免额，或折扣率如 0.80',
  `stackable`      TINYINT      NOT NULL DEFAULT 0 COMMENT '是否可与其他券叠加',
  `priority`       INT          NOT NULL DEFAULT 0 COMMENT '叠加计算顺序（小者先算）',
  `scope_json`     JSON         DEFAULT NULL COMMENT '适用品类/商品/品牌范围',
  `effective_from` DATETIME     NOT NULL,
  `effective_to`   DATETIME     NOT NULL COMMENT '过期后不得被 RAG 命中',
  `status`         TINYINT      NOT NULL DEFAULT 1 COMMENT '1启用 0停用',
  `created_by`     BIGINT UNSIGNED DEFAULT NULL,
  `create_time`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `deleted`        TINYINT      NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`),
  KEY `idx_type_status` (`type`, `status`),
  KEY `idx_effective` (`effective_from`, `effective_to`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='优惠规则（ETL 抽取源）';

DROP TABLE IF EXISTS `coupon_template`;
CREATE TABLE `coupon_template` (
  `id`             BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `promotion_id`   BIGINT UNSIGNED NOT NULL COMMENT '关联 promotion_rule',
  `title`          VARCHAR(128) NOT NULL,
  `total_count`    INT          NOT NULL DEFAULT 0 COMMENT '发放总量，0 不限',
  `issued_count`   INT          NOT NULL DEFAULT 0,
  `per_user_limit` INT          NOT NULL DEFAULT 1,
  `valid_days`     INT          NOT NULL DEFAULT 30 COMMENT '领取后有效天数',
  `effective_from` DATETIME     DEFAULT NULL,
  `effective_to`   DATETIME     DEFAULT NULL,
  `status`         TINYINT      NOT NULL DEFAULT 1,
  `create_time`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `deleted`        TINYINT      NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`),
  KEY `idx_promotion` (`promotion_id`),
  KEY `idx_status` (`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='券模板';

DROP TABLE IF EXISTS `user_coupon`;
CREATE TABLE `user_coupon` (
  `id`          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `user_id`     BIGINT UNSIGNED NOT NULL,
  `template_id` BIGINT UNSIGNED NOT NULL,
  `biz_no`      VARCHAR(64)  NOT NULL COMMENT '幂等键：防重复领取',
  `status`      TINYINT      NOT NULL DEFAULT 0 COMMENT '0未使用 1已使用 2已过期',
  `received_at` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `used_at`     DATETIME     DEFAULT NULL,
  `expire_at`   DATETIME     NOT NULL,
  `order_id`    BIGINT UNSIGNED DEFAULT NULL COMMENT '使用的订单',
  `create_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `deleted`     TINYINT      NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_biz_no` (`biz_no`),
  KEY `idx_user_status` (`user_id`, `status`),
  KEY `idx_expire` (`expire_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户券';

-- ---------------------------------------------------------------------------
-- 6.2.4 购物车与订单
-- ---------------------------------------------------------------------------

DROP TABLE IF EXISTS `cart_item`;
CREATE TABLE `cart_item` (
  `id`          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `user_id`     BIGINT UNSIGNED NOT NULL,
  `product_id`  BIGINT UNSIGNED NOT NULL,
  `quantity`    INT NOT NULL DEFAULT 1,
  `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `deleted`     TINYINT NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_user_product` (`user_id`, `product_id`),
  KEY `idx_user` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='购物车';

DROP TABLE IF EXISTS `order_main`;
CREATE TABLE `order_main` (
  `id`              BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `order_no`        VARCHAR(32)  NOT NULL COMMENT '业务单号（幂等键）',
  `user_id`         BIGINT UNSIGNED NOT NULL,
  `total_amount`    DECIMAL(10,2) NOT NULL COMMENT '商品总额',
  `discount_amount` DECIMAL(10,2) NOT NULL DEFAULT 0 COMMENT '优惠总额',
  `pay_amount`      DECIMAL(10,2) NOT NULL COMMENT '实付',
  `coupon_detail`   JSON DEFAULT NULL COMMENT '所用券快照+计算过程，便于溯源',
  `status`          VARCHAR(32) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/PAID/CANCELLED/CLOSED',
  `pay_time`        DATETIME DEFAULT NULL,
  `remark`          VARCHAR(512) DEFAULT NULL,
  `create_time`     DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time`     DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `deleted`         TINYINT NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_order_no` (`order_no`),
  KEY `idx_user_status` (`user_id`, `status`),
  KEY `idx_create_time` (`create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='订单主表';

DROP TABLE IF EXISTS `order_item`;
CREATE TABLE `order_item` (
  `id`            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `order_id`      BIGINT UNSIGNED NOT NULL,
  `product_id`    BIGINT UNSIGNED NOT NULL,
  `product_title` VARCHAR(255) NOT NULL COMMENT '下单快照',
  `price`         DECIMAL(10,2) NOT NULL COMMENT '下单时单价快照',
  `quantity`      INT NOT NULL,
  `amount`        DECIMAL(10,2) NOT NULL,
  `create_time`   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_order` (`order_id`),
  KEY `idx_product` (`product_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='订单明细';

-- ---------------------------------------------------------------------------
-- 6.2.5 AI 知识库与 ETL
-- ---------------------------------------------------------------------------

DROP TABLE IF EXISTS `ai_kb_document`;
CREATE TABLE `ai_kb_document` (
  `id`             BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `doc_key`        VARCHAR(128) NOT NULL COMMENT '业务唯一键，如 promotion:12',
  `title`          VARCHAR(255) NOT NULL,
  `doc_type`       VARCHAR(32)  NOT NULL COMMENT 'PROMOTION/COUPON/PRODUCT/POLICY/MANUAL',
  `source_type`    VARCHAR(32)  NOT NULL COMMENT 'MYSQL_ETL/UPLOAD',
  `source_table`   VARCHAR(64)  DEFAULT NULL,
  `source_id`      BIGINT UNSIGNED DEFAULT NULL,
  `content`        LONGTEXT     NOT NULL COMMENT '原始正文',
  `version`        INT          NOT NULL DEFAULT 1 COMMENT '内容变化则 +1，用于幂等去重',
  `content_hash`   CHAR(64)     NOT NULL COMMENT '正文 SHA-256，判断是否需要重建向量',
  `chunk_count`    INT          NOT NULL DEFAULT 0,
  `embed_status`   VARCHAR(16)  NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/SUCCESS/FAILED',
  `effective_from` DATETIME     DEFAULT NULL,
  `effective_to`   DATETIME     DEFAULT NULL,
  `create_time`    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time`    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `deleted`        TINYINT NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_doc_key` (`doc_key`),
  KEY `idx_type_status` (`doc_type`, `embed_status`),
  KEY `idx_source` (`source_table`, `source_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='知识库文档（ETL 落库 + 人工上传）';

DROP TABLE IF EXISTS `ai_kb_chunk`;
CREATE TABLE `ai_kb_chunk` (
  `id`          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `document_id` BIGINT UNSIGNED NOT NULL,
  `chunk_index` INT NOT NULL COMMENT '文档内序号',
  `content`     TEXT NOT NULL,
  `token_count` INT DEFAULT NULL,
  `vector_id`   VARCHAR(64) DEFAULT NULL COMMENT 'vector_store 中的 id，便于删除同步',
  `metadata`    JSON DEFAULT NULL COMMENT '元信息标注快照',
  `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_doc_chunk` (`document_id`, `chunk_index`),
  KEY `idx_document` (`document_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='知识分块（可追溯性用）';

DROP TABLE IF EXISTS `ai_etl_job`;
CREATE TABLE `ai_etl_job` (
  `id`             BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `job_type`       VARCHAR(32) NOT NULL COMMENT 'FULL/INCREMENTAL/MANUAL_UPLOAD',
  `trigger_by`     BIGINT UNSIGNED DEFAULT NULL COMMENT '触发人，定时任务为 NULL',
  `status`         VARCHAR(16) NOT NULL DEFAULT 'RUNNING' COMMENT 'RUNNING/SUCCESS/FAILED',
  `watermark_from` DATETIME DEFAULT NULL COMMENT '增量水位起',
  `watermark_to`   DATETIME DEFAULT NULL COMMENT '增量水位止',
  `doc_total`      INT NOT NULL DEFAULT 0,
  `doc_inserted`   INT NOT NULL DEFAULT 0,
  `doc_updated`    INT NOT NULL DEFAULT 0,
  `chunk_total`    INT NOT NULL DEFAULT 0,
  `error_msg`      VARCHAR(1024) DEFAULT NULL,
  `start_time`     DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `end_time`       DATETIME DEFAULT NULL,
  `duration_ms`    BIGINT DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_type_status` (`job_type`, `status`),
  KEY `idx_start_time` (`start_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='ETL 任务记录（水位与监控数据源）';

-- ---------------------------------------------------------------------------
-- 6.2.6 AI 会话、消息与观测
-- ---------------------------------------------------------------------------

DROP TABLE IF EXISTS `ai_chat_session`;
CREATE TABLE `ai_chat_session` (
  `id`              BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `user_id`         BIGINT UNSIGNED NOT NULL,
  `session_key`     VARCHAR(64)  NOT NULL COMMENT '前端生成的会话标识',
  `conversation_id` VARCHAR(128) NOT NULL COMMENT '= userId:sessionKey，与 ChatMemory 对齐',
  `title`           VARCHAR(128) DEFAULT NULL COMMENT '由首轮问题摘要生成',
  `message_count`   INT NOT NULL DEFAULT 0,
  `last_active_at`  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `status`          TINYINT NOT NULL DEFAULT 1 COMMENT '1活跃 0归档',
  `create_time`     DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time`     DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `deleted`         TINYINT NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_conversation` (`conversation_id`),
  KEY `idx_user_active` (`user_id`, `last_active_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='AI 会话';

DROP TABLE IF EXISTS `ai_chat_message`;
CREATE TABLE `ai_chat_message` (
  `id`                BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `session_id`        BIGINT UNSIGNED NOT NULL,
  `conversation_id`   VARCHAR(128) NOT NULL,
  `role`              VARCHAR(16) NOT NULL COMMENT 'user/assistant/system/tool',
  `content`           LONGTEXT DEFAULT NULL COMMENT '正文；工具消息为结果摘要',
  `tool_name`         VARCHAR(64) DEFAULT NULL,
  `tool_input`        TEXT DEFAULT NULL,
  `tool_output`       TEXT DEFAULT NULL,
  `msg_index`         INT NOT NULL COMMENT '会话内顺序，用于回放',
  `prompt_tokens`     INT DEFAULT NULL,
  `completion_tokens` INT DEFAULT NULL,
  `latency_ms`        INT DEFAULT NULL,
  `create_time`       DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_session_index` (`session_id`, `msg_index`),
  KEY `idx_conversation` (`conversation_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='会话消息全量留痕（含工具过程，弥补 ChatMemory 不存工具消息）';

DROP TABLE IF EXISTS `ai_tool_invocation_log`;
CREATE TABLE `ai_tool_invocation_log` (
  `id`              BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `session_id`      BIGINT UNSIGNED DEFAULT NULL,
  `conversation_id` VARCHAR(128) DEFAULT NULL,
  `user_id`         BIGINT UNSIGNED DEFAULT NULL,
  `tool_name`       VARCHAR(64) NOT NULL,
  `args_json`       TEXT DEFAULT NULL COMMENT '脱敏后入参',
  `result_digest`   VARCHAR(1024) DEFAULT NULL COMMENT '出参摘要（截断）',
  `success`         TINYINT NOT NULL DEFAULT 1,
  `error_msg`       VARCHAR(1024) DEFAULT NULL,
  `duration_ms`     INT DEFAULT NULL,
  `round_index`     INT DEFAULT NULL COMMENT '第几轮工具调用',
  `create_time`     DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_session_time` (`session_id`, `create_time`),
  KEY `idx_tool_success` (`tool_name`, `success`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='工具调用日志（可观测性核心表）';

DROP TABLE IF EXISTS `ai_file_record`;
CREATE TABLE `ai_file_record` (
  `id`            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `user_id`       BIGINT UNSIGNED NOT NULL,
  `session_id`    BIGINT UNSIGNED DEFAULT NULL,
  `file_type`     VARCHAR(16) NOT NULL COMMENT 'PDF/IMAGE/ARCHIVE/OTHER',
  `source`        VARCHAR(16) NOT NULL COMMENT 'GENERATED（PDF生成）/DOWNLOADED（资源下载）',
  `original_name` VARCHAR(255) DEFAULT NULL,
  `storage_path`  VARCHAR(512) NOT NULL COMMENT '服务器相对路径（沙箱目录内）',
  `access_url`    VARCHAR(512) NOT NULL COMMENT '受控下载 URL',
  `file_size`     BIGINT DEFAULT NULL,
  `content_hash`  CHAR(64) DEFAULT NULL COMMENT '去重',
  `expire_at`     DATETIME DEFAULT NULL,
  -- create_time / update_time 由 BaseEntity 声明，MyBatis-Plus 的自动填充会写入这两个字段。
  -- 缺列会让该表的所有 insert/select 报 "Unknown column 'update_time'"，功能整体不可用。
  `create_time`   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time`   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `deleted`       TINYINT NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`),
  KEY `idx_user_time` (`user_id`, `create_time`),
  KEY `idx_hash` (`content_hash`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='文件记录（PDF 与资源下载）';

DROP TABLE IF EXISTS `ai_token_usage`;
CREATE TABLE `ai_token_usage` (
  `id`                BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `user_id`           BIGINT UNSIGNED NOT NULL,
  `conversation_id`   VARCHAR(128) DEFAULT NULL,
  `model`             VARCHAR(64) NOT NULL,
  `scene`             VARCHAR(32) NOT NULL COMMENT 'CHAT/INTENT/RAG_REWRITE/RAG_EXPAND/EMBED',
  `prompt_tokens`     INT NOT NULL DEFAULT 0,
  `completion_tokens` INT NOT NULL DEFAULT 0,
  `total_tokens`      INT NOT NULL DEFAULT 0,
  `cost_estimate`     DECIMAL(10,4) DEFAULT NULL,
  `usage_date`        DATE NOT NULL COMMENT '按天聚合用',
  `create_time`       DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_user_date` (`user_id`, `usage_date`),
  KEY `idx_scene_date` (`scene`, `usage_date`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='token 用量（配额与成本控制）';

SET FOREIGN_KEY_CHECKS = 1;
