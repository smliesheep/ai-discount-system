package com.discount.ai.mcptools;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.discount.ai.ai.tool.ResourceDownloadTool;
import com.discount.ai.ai.tool.WebPageFetchTool;
import com.discount.ai.ai.tool.WebSearchTool;

/**
 * 能力服务自检端点。
 *
 * <p><b>为什么需要它</b>：联网搜索能力跑在这个独立进程里，
 * 而"能不能搜到东西"往往要通过主应用的对话才能观察到——一旦对话链路
 * （模型配额、限流）出问题，就无法判断搜索本身是否正常。
 * 实测踩过：DeepSeek 对话配额耗尽（A0429）时，主应用直接失败，
 * 完全看不出搜索通道的死活，白白多轮排查。
 *
 * <p>本端点绕过模型，直接用工具类发起搜索，返回：命中的条数、使用的通道、
 * 以及前几条结果的标题/链接/摘要。运维与联调时优先看这里。
 *
 * <p>用法：{@code GET /selftest/search?q=iPhone%2016%20Pro%20价格}
 */
@RestController
public class CapabilitySelfTestController {

    private final WebSearchTool webSearchTool;
    private final WebPageFetchTool webPageFetchTool;
    private final ResourceDownloadTool resourceDownloadTool;

    public CapabilitySelfTestController(WebSearchTool webSearchTool, WebPageFetchTool webPageFetchTool,
                                        ResourceDownloadTool resourceDownloadTool) {
        this.webSearchTool = webSearchTool;
        this.webPageFetchTool = webPageFetchTool;
        this.resourceDownloadTool = resourceDownloadTool;
    }

    @GetMapping("/selftest/search")
    public Map<String, Object> search(@RequestParam("q") String q,
                                     @RequestParam(value = "topN", defaultValue = "5") Integer topN) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("query", q);
        long start = System.currentTimeMillis();
        Object result;
        try {
            // ToolContext 传 null：搜索不依赖会话上下文
            result = webSearchTool.search(q, topN, null);
        } catch (Exception e) {
            result = "ERROR: " + e.getClass().getSimpleName() + " - " + e.getMessage();
        }
        out.put("costMs", System.currentTimeMillis() - start);
        out.put("result", result);
        return out;
    }

    /** GET /selftest/fetch?url=... : verify the official Fetch channel without going through the model. */
    @GetMapping("/selftest/fetch")
    public Map<String, Object> fetch(@RequestParam("url") String url,
                                     @RequestParam(value = "maxChars", defaultValue = "1500") Integer maxChars) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("url", url);
        long start = System.currentTimeMillis();
        Object result;
        try {
            result = webPageFetchTool.fetch(url, maxChars, null);
        } catch (Exception e) {
            result = "ERROR: " + e.getClass().getSimpleName() + " - " + e.getMessage();
        }
        out.put("costMs", System.currentTimeMillis() - start);
        out.put("result", result);
        return out;
    }

    /** GET /selftest/download?url=...&fileName=... : verify the download capability without the model. */
    @GetMapping("/selftest/download")
    public Map<String, Object> download(@RequestParam("url") String url,
                                        @RequestParam("fileName") String fileName) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("url", url);
        long start = System.currentTimeMillis();
        Object result;
        try {
            result = resourceDownloadTool.download(url, fileName, null);
        } catch (Exception e) {
            result = "ERROR: " + e.getClass().getSimpleName() + " - " + e.getMessage();
        }
        out.put("costMs", System.currentTimeMillis() - start);
        out.put("result", result);
        return out;
    }
}