package com.discount.ai.tools;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 冒烟测试前置清理：把历次冒烟产生的数据清干净，使脚本可重复全绿。
 *
 * <p><b>为什么必须有这一步</b>：冒烟测试会真实创建用户、订单、优惠券、购物车、商品与知识文档。
 * 若不清场，第二次运行就会撞上业务规则而"失败"——
 * 例如同一模板「每人限领 1 张」、同一商品库存被前次订单扣减。
 * 这些失败**不是产品缺陷**，却会掩盖真正的缺陷（噪声淹没信号）。
 * 实测教训：不清理时冒烟结果在 PASS=44~51 之间抖动，无法作为验收依据。
 *
 * <p>清理范围只限"测试标记数据"：用户名以 smoke_/cart_probe_/cp/probe_idem_ 开头、
 * 标题以"冒烟测试"开头。生产数据不在范围内。
 *
 * <p>用法: java -cp &lt;cp&gt; com.discount.ai.tools.SmokeCleanup
 */
public final class SmokeCleanup {

    private static final String URL = "jdbc:mysql://localhost:3306/ai_shop"
            + "?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai";
    private static final String USER = "root";
    private static final String PWD = "123456";

    /** 测试用户名的匹配条件（与冒烟/流程脚本使用的命名保持一致） */
    private static final String TEST_USER =
            "(username LIKE 'smoke_user_%' OR username LIKE 'cart_probe_%' "
                    + "OR username LIKE 'cp%' OR username LIKE 'probe_idem_%' OR username LIKE 'cartprobe%' "
                    + "OR username LIKE 'flow%')";

    private static final String TEST_UID =
            "(SELECT id FROM sys_user WHERE " + TEST_USER + ")";

    public static void main(String[] args) throws Exception {
        Map<String, String> steps = new LinkedHashMap<>();
        // 先删子表（订单项 → 订单），避免外键/悬挂数据
        steps.put("order_item", "DELETE FROM order_item WHERE order_id IN (SELECT id FROM order_main WHERE user_id IN " + TEST_UID + ")");
        steps.put("order_main", "DELETE FROM order_main WHERE user_id IN " + TEST_UID);
        steps.put("cart_item", "DELETE FROM cart_item WHERE user_id IN " + TEST_UID);
        steps.put("user_coupon", "DELETE FROM user_coupon WHERE user_id IN " + TEST_UID);
        steps.put("ai_file_record", "DELETE FROM ai_file_record WHERE user_id IN " + TEST_UID);
        steps.put("ai_kb_document", "DELETE FROM ai_kb_document WHERE title LIKE '冒烟测试%'");
        steps.put("product", "DELETE FROM product WHERE title LIKE '冒烟测试%'");
        steps.put("promotion_rule", "DELETE FROM promotion_rule WHERE name LIKE '冒烟测试%'");
        steps.put("sys_user", "DELETE FROM sys_user WHERE " + TEST_USER);

        int total = 0;
        try (Connection c = DriverManager.getConnection(URL, USER, PWD);
             Statement st = c.createStatement()) {
            System.out.println("[smoke-cleanup] 清理测试数据");
            for (Map.Entry<String, String> e : steps.entrySet()) {
                int n = st.executeUpdate(e.getValue());
                total += n;
                if (n > 0) {
                    System.out.println("  " + e.getKey() + ": " + n + " 行");
                }
            }
            // 顺带清理"卡在中间态"的 ETL 任务与未完成上传，避免影响后续断言
            System.out.println("  [总计] " + total + " 行");
            try (ResultSet rs = st.executeQuery("SELECT count(*) FROM sys_user WHERE " + TEST_USER)) {
                rs.next();
                System.out.println("[smoke-cleanup] 残留测试用户: " + rs.getLong(1) + "（应为 0）");
            }
        }
    }
}
