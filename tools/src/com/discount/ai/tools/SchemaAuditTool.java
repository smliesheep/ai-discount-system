package com.discount.ai.tools;

import java.lang.reflect.Field;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 实体 ↔ 数据库表结构一致性审计。
 *
 * <p><b>为什么需要这个工具</b>：MyBatis-Plus 按实体字段生成 SQL。
 * 若实体有字段而表没有对应列，所有 insert/select 都会报
 * {@code Unknown column 'xxx'}，而且往往只在"第一次真正用到那条链路时"才暴露——
 * 例如 ai_file_record 缺 update_time，导致文件下载与 PDF 记录功能整体 500，
 * 但在只跑对话/商品链路时完全看不出来。
 *
 * <p>本工具把该表所有 @TableName 标注的实体与真实列逐一比对，输出缺失列清单，
 * 使这类"schema 漂移"在几秒内被发现，而不是靠逐个功能点手测。
 *
 * <p>用法: java -cp &lt;cp&gt; com.discount.ai.tools.SchemaAuditTool
 */
public final class SchemaAuditTool {

    private static final String URL = "jdbc:mysql://localhost:3306/ai_shop"
            + "?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai";
    private static final String USER = "root";
    private static final String PWD = "123456";

    /** 显式列出实体类，避免依赖类路径扫描 */
    private static final List<String> ENTITIES = List.of(
            "com.discount.ai.model.entity.SysUser",
            "com.discount.ai.model.entity.SysPermission",
            "com.discount.ai.model.entity.SysOperationLog",
            "com.discount.ai.model.entity.Product",
            "com.discount.ai.model.entity.ProductCategory",
            "com.discount.ai.model.entity.PromotionRule",
            "com.discount.ai.model.entity.CouponTemplate",
            "com.discount.ai.model.entity.UserCoupon",
            "com.discount.ai.model.entity.CartItem",
            "com.discount.ai.model.entity.OrderMain",
            "com.discount.ai.model.entity.OrderItem",
            "com.discount.ai.model.entity.AiKbDocument",
            "com.discount.ai.model.entity.AiKbChunk",
            "com.discount.ai.model.entity.AiEtlJob",
            "com.discount.ai.model.entity.AiChatSession",
            "com.discount.ai.model.entity.AiChatMessage",
            "com.discount.ai.model.entity.AiToolInvocationLog",
            "com.discount.ai.model.entity.AiFileRecord",
            "com.discount.ai.model.entity.AiTokenUsage");

    public static void main(String[] args) throws Exception {
        int problems = 0;
        try (Connection c = DriverManager.getConnection(URL, USER, PWD);
             Statement st = c.createStatement()) {

            Set<String> extraColumnsInDb = new LinkedHashSet<>();
            List<String> dbTables = new ArrayList<>();
            try (ResultSet rs = st.executeQuery(
                    "SELECT table_name FROM information_schema.tables WHERE table_schema='ai_shop'")) {
                while (rs.next()) {
                    dbTables.add(rs.getString(1));
                }
            }

            for (String className : ENTITIES) {
                Class<?> clazz = Class.forName(className);
                String table = tableNameOf(clazz);
                if (table == null) {
                    continue;
                }
                if (!dbTables.contains(table)) {
                    System.out.println("[MISSING TABLE] " + table + "  (实体 " + clazz.getSimpleName() + ")");
                    problems++;
                    continue;
                }

                Set<String> columns = columnsOf(st, table);
                List<String> missing = new ArrayList<>();
                for (Field f : allFields(clazz)) {
                    String col = camelToSnake(f.getName());
                    if (!columns.contains(col)) {
                        missing.add(f.getName() + " -> " + col);
                    }
                }
                if (!missing.isEmpty()) {
                    System.out.println("[MISSING COLUMN] " + table + "  (实体 " + clazz.getSimpleName() + ")");
                    missing.forEach(m -> System.out.println("    " + m));
                    problems += missing.size();
                } else {
                    System.out.println("[OK] " + table + " (" + columns.size() + " 列)");
                }
            }

            System.out.println("\n===== 审计结果: " + problems + " 处不一致 =====");
        }
        if (problems > 0) {
            System.exit(1);
        }
    }

    private static String tableNameOf(Class<?> clazz) {
        com.baomidou.mybatisplus.annotation.TableName ann =
                clazz.getAnnotation(com.baomidou.mybatisplus.annotation.TableName.class);
        return ann == null ? null : ann.value();
    }

    private static Set<String> columnsOf(Statement st, String table) throws Exception {
        Set<String> cols = new LinkedHashSet<>();
        try (ResultSet rs = st.executeQuery(
                "SELECT column_name FROM information_schema.columns WHERE table_schema='ai_shop' AND table_name='"
                        + table + "'")) {
            while (rs.next()) {
                cols.add(rs.getString(1).toLowerCase(Locale.ROOT));
            }
        }
        return cols;
    }

    private static List<Field> allFields(Class<?> clazz) {
        Map<String, Field> fields = new LinkedHashMap<>();
        Class<?> cur = clazz;
        while (cur != null && cur != Object.class) {
            for (Field f : cur.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) {
                    continue;
                }
                fields.putIfAbsent(f.getName(), f);
            }
            cur = cur.getSuperclass();
        }
        return new ArrayList<>(fields.values());
    }

    static String camelToSnake(String s) {
        StringBuilder sb = new StringBuilder();
        for (char ch : s.toCharArray()) {
            if (Character.isUpperCase(ch)) {
                sb.append('_').append(Character.toLowerCase(ch));
            } else {
                sb.append(ch);
            }
        }
        return sb.toString();
    }
}
