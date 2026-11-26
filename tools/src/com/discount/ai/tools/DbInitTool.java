package com.discount.ai.tools;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * 数据库初始化命令行工具（本机无 mysql 客户端时使用）。
 *
 * <p>用法：
 * <pre>
 * java -cp &lt;classpath&gt; com.discount.ai.tools.DbInitTool \
 *      --mysql-url jdbc:mysql://localhost:3306 --mysql-user root --mysql-password xxx \
 *      --pg-url jdbc:postgresql://localhost:5432/postgres --pg-user postgres --pg-password xxx \
 *      --sql-dir ./sql
 * </pre>
 *
 * <p>依赖：mysql-connector-j、postgresql（见 .tools/dbinit-classpath.txt）。
 */
public final class DbInitTool {

    private static final String MYSQL_DB = "ai_shop";
    private static final String PG_DB = "ai_shop_vector";

    public static void main(String[] args) throws Exception {
        Args a = Args.parse(args);
        Path sqlDir = Paths.get(a.get("sql-dir", "./sql"));

        System.out.println("[1/6] 连接 MySQL 服务器 ...");
        try (Connection root = DriverManager.getConnection(
                a.get("mysql-url", "jdbc:mysql://localhost:3306") + "/?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true&useSSL=false",
                a.get("mysql-user", "root"), a.require("mysql-password"))) {
            System.out.println("      连接成功: " + root.getMetaData().getDatabaseProductVersion());

            System.out.println("[2/6] 创建数据库 " + MYSQL_DB + " ...");
            execute(root, "CREATE DATABASE IF NOT EXISTS `" + MYSQL_DB + "` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci");
            System.out.println("      完成");
        }

        try (Connection db = DriverManager.getConnection(
                a.get("mysql-url", "jdbc:mysql://localhost:3306") + "/" + MYSQL_DB
                        + "?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true&useSSL=false&allowMultiQueries=true",
                a.get("mysql-user", "root"), a.require("mysql-password"))) {

            System.out.println("[3/6] 执行业务库建表脚本 schema-mysql.sql ...");
            int n1 = runScript(db, sqlDir.resolve("schema-mysql.sql"));
            System.out.println("      执行语句数: " + n1);

            System.out.println("[4/6] 执行初始化数据 data-init.sql ...");
            int n2 = runScript(db, sqlDir.resolve("data-init.sql"));
            System.out.println("      执行语句数: " + n2);

            System.out.println("      校验表数量: " + countTables(db, MYSQL_DB) + " 张");
            System.out.println("      商品行数  : " + scalar(db, "SELECT COUNT(*) FROM product"));
            System.out.println("      优惠规则  : " + scalar(db, "SELECT COUNT(*) FROM promotion_rule"));
            System.out.println("      券模板    : " + scalar(db, "SELECT COUNT(*) FROM coupon_template"));
            System.out.println("      权限点    : " + scalar(db, "SELECT COUNT(*) FROM sys_permission"));
        }

        System.out.println("[5/6] 连接 PostgreSQL 并创建数据库 " + PG_DB + " ...");
        try (Connection pgRoot = DriverManager.getConnection(
                a.get("pg-url", "jdbc:postgresql://localhost:5432/postgres"),
                a.get("pg-user", "postgres"), a.require("pg-password"))) {
            System.out.println("      连接成功: " + pgRoot.getMetaData().getDatabaseProductVersion());
            boolean exists;
            try (PreparedStatement ps = pgRoot.prepareStatement("SELECT 1 FROM pg_database WHERE datname = ?")) {
                ps.setString(1, PG_DB);
                try (ResultSet rs = ps.executeQuery()) {
                    exists = rs.next();
                }
            }
            if (exists) {
                System.out.println("      数据库已存在，跳过创建");
            } else {
                // CREATE DATABASE 不支持参数占位符，此处数据库名为常量，无注入风险
                execute(pgRoot, "CREATE DATABASE " + PG_DB);
                System.out.println("      创建完成");
            }
        }

        System.out.println("[6/6] 执行向量库脚本 pgvector-init.sql ...");
        try (Connection pg = DriverManager.getConnection(
                a.get("pg-url", "jdbc:postgresql://localhost:5432/postgres").replace("/postgres", "/" + PG_DB),
                a.get("pg-user", "postgres"), a.require("pg-password"))) {
            int n3 = runScript(pg, sqlDir.resolve("pgvector-init.sql"));
            System.out.println("      执行语句数: " + n3);
            System.out.println("      pgvector 版本: " + scalar(pg,
                    "SELECT extversion FROM pg_extension WHERE extname = 'vector'"));
            System.out.println("      vector_store 维度: " + scalar(pg,
                    "SELECT atttypmod - 4 FROM pg_attribute WHERE attrelid = 'vector_store'::regclass AND attname = 'embedding'"));
            System.out.println("      vector_store 行数: " + scalar(pg, "SELECT count(*) FROM vector_store"));
        }

        System.out.println("\n=== 数据库初始化完成 ===");
    }

    /** 按分号切分并逐条执行 SQL 脚本；忽略空行与纯注释行。 */
    private static int runScript(Connection conn, Path file) throws IOException, SQLException {
        if (!Files.exists(file)) {
            throw new IOException("脚本不存在: " + file.toAbsolutePath());
        }
        String raw = Files.readString(file, StandardCharsets.UTF_8);
        List<String> statements = splitStatements(raw);
        int executed = 0;
        for (String sql : statements) {
            try (Statement st = conn.createStatement()) {
                st.execute(sql);
            } catch (SQLException e) {
                System.err.println("执行失败: " + e.getMessage());
                System.err.println("SQL 片段: " + sql.substring(0, Math.min(300, sql.length())));
                throw e;
            }
            executed++;
        }
        return executed;
    }

    /**
     * 简易 SQL 分号切分：正确跳过单引号字符串、双引号标识符、-- 行注释、/* *&#47; 块注释
     * 以及 $$ 包裹体。够用于本项目脚本（不含存储过程）。
     */
    static List<String> splitStatements(String raw) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean inSingle = false, inDouble = false, inLineComment = false, inBlockComment = false;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            char next = (i + 1 < raw.length()) ? raw.charAt(i + 1) : '\0';

            if (inLineComment) {
                if (c == '\n') {
                    inLineComment = false;
                    cur.append(c);
                }
                continue;
            }
            if (inBlockComment) {
                if (c == '*' && next == '/') {
                    inBlockComment = false;
                    i++;
                }
                continue;
            }
            if (!inSingle && !inDouble && c == '-' && next == '-') {
                inLineComment = true;
                i++;
                continue;
            }
            if (!inSingle && !inDouble && c == '/' && next == '*') {
                inBlockComment = true;
                i++;
                continue;
            }
            if (c == '\'' && !inDouble) {
                // 处理 '' 转义
                if (inSingle && next == '\'') {
                    cur.append(c).append(next);
                    i++;
                    continue;
                }
                inSingle = !inSingle;
                cur.append(c);
                continue;
            }
            if (c == '"' && !inSingle) {
                inDouble = !inDouble;
                cur.append(c);
                continue;
            }
            if (c == ';' && !inSingle && !inDouble) {
                String sql = cur.toString().trim();
                if (!sql.isEmpty()) {
                    out.add(sql);
                }
                cur.setLength(0);
                continue;
            }
            cur.append(c);
        }
        String tail = cur.toString().trim();
        if (!tail.isEmpty()) {
            out.add(tail);
        }
        return out;
    }

    private static void execute(Connection conn, String sql) throws SQLException {
        try (Statement st = conn.createStatement()) {
            st.execute(sql);
        }
    }

    private static long countTables(Connection conn, String db) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = ? AND table_type = 'BASE TABLE'")) {
            ps.setString(1, db);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    private static String scalar(Connection conn, String sql) {
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            return rs.next() ? String.valueOf(rs.getObject(1)) : "(空)";
        } catch (SQLException e) {
            return "(查询失败: " + e.getMessage() + ")";
        }
    }

    /** 极简参数解析：--key value / --key=value */
    private static final class Args {
        private final java.util.Map<String, String> map = new java.util.HashMap<>();

        static Args parse(String[] argv) {
            Args a = new Args();
            for (int i = 0; i < argv.length; i++) {
                String s = argv[i];
                if (!s.startsWith("--")) {
                    continue;
                }
                String key = s.substring(2);
                if (key.contains("=")) {
                    int p = key.indexOf('=');
                    a.map.put(key.substring(0, p), key.substring(p + 1));
                } else if (i + 1 < argv.length && !argv[i + 1].startsWith("--")) {
                    a.map.put(key, argv[++i]);
                } else {
                    a.map.put(key, "true");
                }
            }
            return a;
        }

        String get(String k, String def) {
            return map.getOrDefault(k, def);
        }

        String require(String k) {
            String v = map.get(k);
            if (v == null || v.isEmpty()) {
                throw new IllegalArgumentException("缺少必填参数 --" + k);
            }
            return v;
        }
    }
}
