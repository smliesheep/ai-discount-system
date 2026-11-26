package com.discount.ai.ai.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * AI 能力配置：{@code app.ai.*}。
 *
 * <p>见《开发设计文档》7.1、7.3、7.5、9.1。
 */
@Data
@ConfigurationProperties(prefix = "app.ai")
public class AiProperties {

    /** 当前启用的对话模型 Provider：deepseek | qwen */
    private String activeProvider = "deepseek";

    private Models models = new Models();
    private Chat chat = new Chat();
    private Memory memory = new Memory();
    private Rag rag = new Rag();
    private Tool tool = new Tool();
    private Quota quota = new Quota();

    @Data
    public static class Models {
        /** 主模型（由 activeProvider 决定实际值，见 yml） */
        private String primary = "deepseek-chat";
        /** 降级模型 */
        private String fallback = "deepseek-chat";
        /** 轻任务模型（意图识别/查询改写/多查询扩展） */
        private String cheap = "deepseek-chat";
    }

    @Data
    public static class Chat {
        /** 工具调用最大轮次（ReAct 循环上限） */
        private int maxToolRounds = 6;
        /** 单次请求总超时（毫秒） */
        private long requestTimeoutMs = 120000L;
        /** 是否向模型暴露工具 */
        private boolean toolsEnabled = true;
        /** 流式输出时的超时（毫秒） */
        private long streamTimeoutMs = 180000L;
    }

    @Data
    public static class Memory {
        /** 记忆窗口消息条数 */
        private int maxMessages = 20;
    }

    @Data
    public static class Rag {
        /** 向量维度，必须与 Embedding 模型输出维度及 vector_store 表列定义一致 */
        private int dimensions = 1024;
        private int topK = 5;
        private double similarityThreshold = 0.35;
        /** 多查询扩展生成的查询数 */
        private int multiQueryCount = 3;
        /** 是否启用查询重写 */
        private boolean rewriteEnabled = true;
        /** 是否启用多查询扩展 */
        private boolean multiQueryEnabled = true;
        /** 分块大小（token） */
        private int chunkSize = 800;
        /** 分块最小字符数 */
        private int minChunkSizeChars = 350;
        /** 分块重叠（token） */
        private int chunkOverlap = 100;
        /** ETL 每次向量化最大文档数，防止一次拉爆 */
        private int etlBatchSize = 50;
    }

    @Data
    public static class Tool {
        private long webSearchTimeoutMs = 8000L;
        private long webFetchTimeoutMs = 10000L;
        private long maxDownloadBytes = 20L * 1024 * 1024;
        private int maxPdfRows = 200;
        private String userAgent = "Mozilla/5.0 (compatible; AiDiscountShop/1.0)";
        /** 联网搜索服务地址（可配置替换） */
        private String searchApiUrl = "";
        private String searchApiKey = "";
        /** 网页抓取域名白名单 */
        private List<String> fetchAllowDomains = new ArrayList<>();
        /** 资源下载域名白名单 */
        private List<String> downloadAllowDomains = new ArrayList<>();
        /** 资源下载扩展名白名单 */
        private List<String> downloadAllowExtensions = new ArrayList<>(List.of("pdf", "csv", "xlsx", "txt", "docx", "png", "jpg"));
    }

    @Data
    public static class Quota {
        /** 单用户每日 token 上限 */
        private long dailyTokenLimit = 200000L;
    }
}
