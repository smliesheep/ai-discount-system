-- ============================================================================
-- AI 智能电商优惠系统 - 初始化数据
-- 执行：mysql -uroot -p ai_shop < sql/data-init.sql
-- 前置：已执行 sql/schema-mysql.sql
-- 注意：admin 用户的 password 由应用启动时的 AdminAccountInitializer 自动
--       写入 BCrypt 密文（默认口令 Admin@123），此处不写死密文。
-- ============================================================================

SET NAMES utf8mb4;

-- ---------------------------------------------------------------------------
-- 角色权限（AOP 权限校验数据源）
-- ---------------------------------------------------------------------------
DELETE FROM `sys_permission`;
INSERT INTO `sys_permission` (`role_code`, `perm_code`) VALUES
 ('ADMIN', 'kb:read'),
 ('ADMIN', 'kb:write'),
 ('ADMIN', 'etl:run'),
 ('ADMIN', 'promotion:write'),
 ('ADMIN', 'product:write'),
 ('ADMIN', 'observe:read'),
 ('ADMIN', 'user:manage'),
 ('USER',  'chat:use'),
 ('USER',  'coupon:receive');

-- ---------------------------------------------------------------------------
-- 管理员账号（password 为占位，启动时由 AdminAccountInitializer 覆盖为 BCrypt）
-- ---------------------------------------------------------------------------
INSERT INTO `sys_user` (`username`, `password`, `nickname`, `role_code`, `status`)
VALUES ('admin', 'PENDING_INIT', '超级管理员', 'ADMIN', 1)
ON DUPLICATE KEY UPDATE `role_code` = 'ADMIN', `status` = 1;

-- ---------------------------------------------------------------------------
-- 类目
-- ---------------------------------------------------------------------------
DELETE FROM `product_category`;
INSERT INTO `product_category` (`parent_id`, `name`, `sort_no`) VALUES
 (0, '美妆', 1),
 (0, '数码', 2),
 (0, '食品', 3),
 (0, '家居', 4);

-- ---------------------------------------------------------------------------
-- 优惠规则（RAG ETL 的知识源）
-- ---------------------------------------------------------------------------
DELETE FROM `promotion_rule`;
INSERT INTO `promotion_rule`
 (`name`, `type`, `threshold`, `discount_value`, `stackable`, `priority`, `scope_json`,
  `effective_from`, `effective_to`, `status`)
VALUES
 ('满300减50', 'FULL_REDUCE', 300.00, 50.00, 1, 10, '{"categoryIds":[1,2,3,4]}',
  '2025-01-01 00:00:00', '2027-12-31 23:59:59', 1),
 ('全场8折券', 'DISCOUNT', 0.00, 0.80, 0, 20, '{"categoryIds":[]}',
  '2025-01-01 00:00:00', '2027-12-31 23:59:59', 1),
 ('新客立减20', 'NEW_USER', 0.00, 20.00, 0, 5, '{"categoryIds":[]}',
  '2025-01-01 00:00:00', '2027-12-31 23:59:59', 1),
 ('满500减100', 'FULL_REDUCE', 500.00, 100.00, 1, 15, '{"categoryIds":[2]}',
  '2025-01-01 00:00:00', '2027-12-31 23:59:59', 1),
 ('美妆专享减30', 'CASH', 150.00, 30.00, 0, 30, '{"categoryIds":[1]}',
  '2025-01-01 00:00:00', '2027-12-31 23:59:59', 1),
 ('已过期测试券', 'CASH', 0.00, 10.00, 0, 99, '{"categoryIds":[]}',
  '2024-01-01 00:00:00', '2024-06-30 23:59:59', 0);

-- ---------------------------------------------------------------------------
-- 券模板
-- ---------------------------------------------------------------------------
DELETE FROM `coupon_template`;
INSERT INTO `coupon_template`
 (`promotion_id`, `title`, `total_count`, `issued_count`, `per_user_limit`, `valid_days`,
  `effective_from`, `effective_to`, `status`)
VALUES
 ((SELECT id FROM promotion_rule WHERE name = '满300减50' LIMIT 1), '满300减50券', 1000, 0, 1, 30, '2025-01-01 00:00:00', '2027-12-31 23:59:59', 1),
 ((SELECT id FROM promotion_rule WHERE name = '全场8折券' LIMIT 1), '全场8折券', 500, 0, 1, 15, '2025-01-01 00:00:00', '2027-12-31 23:59:59', 1),
 ((SELECT id FROM promotion_rule WHERE name = '新客立减20' LIMIT 1), '新客立减20券', 2000, 0, 1, 7, '2025-01-01 00:00:00', '2027-12-31 23:59:59', 1),
 ((SELECT id FROM promotion_rule WHERE name = '满500减100' LIMIT 1), '满500减100券', 300, 0, 1, 30, '2025-01-01 00:00:00', '2027-12-31 23:59:59', 1),
 ((SELECT id FROM promotion_rule WHERE name = '美妆专享减30' LIMIT 1), '美妆专享减30券', 800, 0, 2, 30, '2025-01-01 00:00:00', '2027-12-31 23:59:59', 1);

-- ---------------------------------------------------------------------------
-- 商品（含国货面霜，供 UC-01 走查使用）
-- ---------------------------------------------------------------------------
DELETE FROM `product`;
INSERT INTO `product`
 (`category_id`, `title`, `brand`, `origin`, `description`, `price`, `stock`, `sales`, `status`, `tags`, `spec_json`)
VALUES
 ((SELECT id FROM product_category WHERE name = '美妆' LIMIT 1),
  '氨基酸温和洁面乳 120g', '佰草集', '中国',
  '氨基酸表活配方，温和清洁不紧绷，适合敏感肌日常使用。', 89.00, 100, 320, 1, '国货,洁面,敏感肌', '{"净含量":"120g"}'),

 ((SELECT id FROM product_category WHERE name = '美妆' LIMIT 1),
  '紧致抗皱面霜 50g', '百雀羚', '中国',
  '含人参提取物与多肽成分，主打紧致抗皱，适合熟龄肌秋冬使用。', 159.00, 80, 210, 1, '国货,面霜,抗皱', '{"净含量":"50g"}'),

 ((SELECT id FROM product_category WHERE name = '美妆' LIMIT 1),
  '补水保湿面霜 50g', '自然堂', '中国',
  '喜马拉雅冰川水配方，主打补水保湿，质地清爽易吸收，适合日常护理。', 129.00, 90, 180, 1, '国货,面霜,保湿', '{"净含量":"50g"}'),

 ((SELECT id FROM product_category WHERE name = '美妆' LIMIT 1),
  '高端修护面霜 50g', '兰蔻', '法国',
  '进口高端修护面霜，主打屏障修护与抗初老。', 680.00, 30, 60, 1, '进口,面霜,修护', '{"净含量":"50g"}'),

 ((SELECT id FROM product_category WHERE name = '数码' LIMIT 1),
  '智能手机 12+256G', '某品牌', '中国',
  '旗舰芯片，6.7 英寸高刷屏，5000mAh 电池。', 2499.00, 50, 120, 1, '数码,手机,5G',
  '{"内存":"12G","存储":"256G"}'),

 ((SELECT id FROM product_category WHERE name = '数码' LIMIT 1),
  '降噪蓝牙耳机', '某品牌', '中国',
  '主动降噪 42dB，续航 36 小时，支持多设备切换。', 399.00, 200, 540, 1, '数码,耳机,降噪',
  '{"降噪深度":"42dB"}'),

 ((SELECT id FROM product_category WHERE name = '数码' LIMIT 1),
  '便携充电宝 20000mAh', '某品牌', '中国',
  '20000mAh 大容量，支持 22.5W 快充，可上飞机。', 129.00, 150, 430, 1, '数码,充电宝', '{"容量":"20000mAh"}'),

 ((SELECT id FROM product_category WHERE name = '食品' LIMIT 1),
  '云南小粒咖啡豆 500g', '某品牌', '中国',
  '中度烘焙，坚果与巧克力风味，适合手冲与意式。', 79.00, 300, 610, 1, '食品,咖啡', '{"净含量":"500g"}'),

 ((SELECT id FROM product_category WHERE name = '家居' LIMIT 1),
  '记忆棉护颈枕', '某品牌', '中国',
  '慢回弹记忆棉，人体工学曲线设计，可拆洗枕套。', 159.00, 120, 260, 1, '家居,枕头', '{}'),

 ((SELECT id FROM product_category WHERE name = '家居' LIMIT 1),
  '全棉四件套 1.8m', '某品牌', '中国',
  '100% 新疆长绒棉，亲肤透气，适合双人床。', 299.00, 80, 150, 1, '家居,床品', '{"尺寸":"1.8m"}');

-- ---------------------------------------------------------------------------
-- 静态政策文档（知识库人工文档，供 ETL 一并向量化）
-- ---------------------------------------------------------------------------
DELETE FROM `ai_kb_document` WHERE `source_type` = 'MANUAL';
INSERT INTO `ai_kb_document`
 (`doc_key`, `title`, `doc_type`, `source_type`, `source_table`, `source_id`,
  `content`, `version`, `content_hash`, `chunk_count`, `embed_status`, `effective_from`, `effective_to`)
VALUES
 ('policy:aftersale', '售后服务政策', 'POLICY', 'MANUAL', NULL, NULL,
  '【售后服务政策】\n1. 七天无理由退货：自签收之日起 7 个自然日内，商品未使用、包装完整，可申请无理由退货，运费由买家承担（质量问题由平台承担）。\n2. 十五天换货：自签收之日起 15 个自然日内，出现非人为质量问题的，可申请换货。\n3. 正品保障：平台所售商品均为品牌正品，支持专柜验货。\n4. 优惠券退还：订单取消或退货后，使用的优惠券若在有效期内，将原路退回；已过期的优惠券不予补发。\n5. 发票：支持开具电子发票，下单时可填写抬头与税号，发货后 3 个工作日内开具。',
  1, 'PLACEHOLDER_HASH_AFTERSALE', 0, 'PENDING', '2025-01-01 00:00:00', '2027-12-31 23:59:59'),

 ('policy:coupon-rule', '优惠券使用与叠加规则', 'POLICY', 'MANUAL', NULL, NULL,
  '【优惠券使用与叠加规则】\n1. 满减券：订单金额需达到门槛金额（含门槛本身）方可使用，例如"满300减50"表示订单商品总额不低于 300.00 元时可减 50.00 元。\n2. 折扣券：按订单商品总额乘以折扣率计算，例如"全场8折券"即实付 = 原价 × 0.80。\n3. 叠加规则：标记为"可叠加"的优惠券可以与其他可叠加优惠券同时使用，按优先级数值从小到大依次计算；标记为"不可叠加"的优惠券只能单独使用，不能与任何其他优惠券同用。\n4. 最优方案：当存在多种组合时，系统自动选择对用户最有利（实付最低）的方案。\n5. 叠加计算顺序示例：订单 600 元，先使用优先级 10 的"满500减100"得到 500 元，再使用优先级 20 的"全场8折券"得到 400 元，实付 400.00 元。\n6. 每张券只能使用一次，使用后状态变为已使用；未使用的券在有效期结束后自动变为已过期。\n7. 优惠券不找零、不兑现、不可转赠。',
  1, 'PLACEHOLDER_HASH_COUPON', 0, 'PENDING', '2025-01-01 00:00:00', '2027-12-31 23:59:59'),

 ('policy:shipping', '配送与时效说明', 'POLICY', 'MANUAL', NULL, NULL,
  '【配送与时效说明】\n1. 现货商品：付款后 24 小时内出库，一线城市 1-2 天送达，其他地区 2-4 天送达。\n2. 预售商品：以下单页标注的发货时间为准。\n3. 运费：单笔订单实付满 99 元免运费，未满 99 元收取 8 元运费。\n4. 配送范围：全国（港澳台及偏远地区部分商品除外）。\n5. 签收提示：请当面验货，如外包装破损请拒收并联系客服。',
  1, 'PLACEHOLDER_HASH_SHIPPING', 0, 'PENDING', '2025-01-01 00:00:00', '2027-12-31 23:59:59');
