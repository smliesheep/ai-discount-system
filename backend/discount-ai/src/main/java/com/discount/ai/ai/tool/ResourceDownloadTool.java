package com.discount.ai.ai.tool;

import com.discount.ai.ai.config.AiProperties;
import com.discount.ai.ai.support.DownloadResult;
import com.discount.ai.ai.support.FileHashUtils;
import com.discount.ai.ai.support.FileSignUtils;
import com.discount.ai.ai.support.HttpSupport;
import com.discount.ai.ai.support.ToolContextHelper;
import com.discount.ai.ai.support.UrlSecurityUtils;
import com.discount.ai.common.result.ResultCode;
import com.discount.ai.dao.mapper.AiFileRecordMapper;
import com.discount.ai.model.entity.AiFileRecord;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.Duration;
import java.util.List;
import java.util.Locale;

/**
 * 资源下载工具：把用户/模型找到的站外资源（报告 PDF、数据 CSV、图片等）
 * 下载到服务端沙箱，并返回一个带签名的一次性下载地址。
 *
 * <p><b>职责边界</b>：只下载<b>白名单域名 + 白名单扩展名</b>的资源，
 * 不做内容解析、不做格式转换（PDF 生成走 {@code PdfGenerateTool}）。
 *
 * <p><b>安全边界（本类是全项目攻击面最大的工具，逐项说明）</b>：
 * <ol>
 *   <li><b>扩展名白名单</b>：拒绝 exe/sh/jar/bat 等可执行文件，
 *       避免把服务端变成"恶意软件分发镜像"；文案取
 *       {@link ResultCode#FILE_TYPE_NOT_ALLOWED} 的语义；</li>
 *   <li><b>SSRF 与域名白名单</b>：见 {@link UrlSecurityUtils}，
 *       重定向每一跳重新校验（不允许用 302 跳到内网）；</li>
 *   <li><b>路径穿越防护</b>：文件名中的 {@code ..} 与绝对路径一律拒绝，
 *       且最终目标路径 {@code normalize()} 后必须 {@code startsWith(沙箱根)}，
 *       文案取 {@link ResultCode#PATH_TRAVERSAL_REJECTED}；</li>
 *   <li><b>落盘隔离</b>：每个用户一个子目录 {@code {sandboxRoot}/{userId}/}，
 *       文件名带时间戳，互不覆盖；</li>
 *   <li><b>体积上限</b>：边写边累加，超过 {@code app.ai.tool.max-download-bytes}
 *       立即中止并<b>删除半成品文件</b>，不留垃圾、不撑爆磁盘；</li>
 *   <li><b>可追溯</b>：成功后写 {@code ai_file_record}，
 *       记录的 {@code user_id} 只来自 {@link ToolContextHelper#userId}（模型无法伪造）。</li>
 * </ol>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ResourceDownloadTool {

    /** 来源标识：资源下载 */
    private static final String SOURCE_DOWNLOADED = "DOWNLOADED";

    /** 文件名最大保留长度，避免超出 varchar(255) */
    private static final int MAX_NAME_LEN = 120;

    private final AiProperties props;

    private final AiFileRecordMapper fileRecordMapper;

    @Value("${app.file.sandbox-root:./data/files}")
    private String sandboxRoot;

    @Value("${app.file.public-base-url:http://localhost:8080/api/file}")
    private String publicBaseUrl;

    @Value("${app.file.sign-secret:dev-sign-secret-change-me}")
    private String signSecret;

    @Value("${app.file.sign-expire-minutes:60}")
    private long signExpireMinutes;

    /** 制品归属账号（MCP 调用无 ToolContext 时兜底，详见 PdfGenerateTool 同名字段说明） */
    @Value("${app.file.artifact-owner-id:1}")
    private Long artifactOwnerId;

    @Tool(name = "resourceDownload", description = """
            把站外资源文件（PDF 报告、CSV/XLSX 数据表、图片等）下载到服务端沙箱，\
            并返回一个有时效的下载地址。适用场景：用户要求"把这份报表/图片保存下来"、\
            "下载这个链接里的文件"等需要落地文件的诉求。\
            输入 fileUrl 为文件直链，必须 http:// 或 https:// 开头；fileName 为保存用的文件名，\
            必须带扩展名，且扩展名需在白名单内（pdf、csv、xlsx、txt、docx、png、jpg）。\
            返回 url（带签名的下载地址，可直接给用户）、size（字节数）、fileName。\
            失败时会返回 success=false 与原因：\
            · "不支持的文件类型" —— 换一个允许的扩展名，不要反复重试；\
            · "非法路径" —— 文件名里不要带路径或 ..，只给纯文件名；\
            · "域名不在白名单" / "内网地址" —— 该来源被安全策略禁止，请停止尝试；\
            · 超过体积上限或网络失败 —— 可稍后重试一次。\
            失败时不要向用户谎称"已下载成功"。
            """)
    public ToolResult<DownloadResult> download(
            @ToolParam(description = "资源文件的直链地址，必须以 http:// 或 https:// 开头")
            String fileUrl,
            @ToolParam(description = "保存用的文件名（含扩展名，如 report.pdf、data.csv），不要带目录路径")
            String fileName,
            ToolContext toolContext) {

        AiProperties.Tool tool = props == null ? null : props.getTool();
        Path target = null;
        try {
            if (tool == null) {
                return ToolResult.fail("工具配置缺失（app.ai.tool），暂时无法下载资源");
            }
            if (fileUrl == null || fileUrl.isBlank()) {
                return ToolResult.fail("文件地址为空，请提供以 http:// 或 https:// 开头的文件直链");
            }
            if (fileName == null || fileName.isBlank()) {
                return ToolResult.fail("文件名为空，请提供带扩展名的文件名（如 report.pdf）");
            }

            Long userId = ToolContextHelper.userId(toolContext);
            if (userId == null) {
                // 同 PdfGenerateTool：经 MCP 调用无 ToolContext，回退到制品归属账号
                userId = artifactOwnerId == null ? 1L : artifactOwnerId;
                log.info("资源下载未取到 ToolContext，归属到制品账号 userId={}", userId);
            }
            Long sessionId = ToolContextHelper.sessionId(toolContext);

            // ---------- 1. 扩展名白名单（先拒绝可执行文件，再谈下载） ----------
            String ext = FileSignUtils.extensionOf(fileName);
            List<String> allowExt = tool.getDownloadAllowExtensions() == null
                    ? List.of() : tool.getDownloadAllowExtensions();
            boolean extAllowed = allowExt.stream()
                    .filter(e -> e != null && !e.isBlank())
                    .map(e -> e.trim().toLowerCase(Locale.ROOT).replace(".", ""))
                    .anyMatch(e -> e.equals(ext));
            if (ext.isEmpty() || !extAllowed) {
                log.warn("下载被拒绝（扩展名不在白名单）: userId={} fileName={} ext={}", userId, fileName, ext);
                return ToolResult.fail(ResultCode.FILE_TYPE_NOT_ALLOWED.getMessage()
                        + "（仅支持：" + String.join("、", allowExt) + "）。"
                        + "请换一个允许的扩展名，不要反复重试同一文件");
            }

            // ---------- 2. 地址安全校验（协议/端口/SSRF/域名白名单） ----------
            UrlSecurityUtils.Verdict verdict =
                    UrlSecurityUtils.verify(fileUrl, tool.getDownloadAllowDomains());
            if (!verdict.ok()) {
                log.warn("下载被拒绝（地址校验）: userId={} url={} reason={}", userId, fileUrl, verdict.reason());
                return ToolResult.fail(verdict.reason());
            }

            // ---------- 3. 路径穿越防护 ----------
            Path safeTarget = resolveSandboxTarget(userId, fileName);
            if (safeTarget == null) {
                log.warn("下载被拒绝（路径穿越）: userId={} fileName={} sandboxRoot={}",
                        userId, fileName, sandboxRoot);
                return ToolResult.fail(ResultCode.PATH_TRAVERSAL_REJECTED.getMessage()
                        + "（文件名不能包含路径分隔符或 ..）；请只提供纯文件名后重试");
            }
            target = safeTarget;

            // ---------- 4. 流式下载并限制体积 ----------
            Files.createDirectories(target.getParent());
            long maxBytes = tool.getMaxDownloadBytes() <= 0 ? 20L * 1024 * 1024 : tool.getMaxDownloadBytes();
            HttpSupport.DownloadOutcome outcome;
            try {
                outcome = HttpSupport.downloadTo(verdict.uri().toString(), tool.getUserAgent(),
                        tool.getWebFetchTimeoutMs(), maxBytes, target,
                        hop -> {
                            UrlSecurityUtils.Verdict v =
                                    UrlSecurityUtils.verify(hop, tool.getDownloadAllowDomains());
                            return v.ok() ? null : v.reason();
                        });
            } catch (HttpSupport.DownloadLimitExceededException e) {
                deleteQuietly(target);
                log.warn("下载超出体积上限已中止: userId={} url={} max={}B", userId, verdict.uri(), maxBytes);
                return ToolResult.fail("该文件超过允许的下载体积上限（" + (maxBytes / 1024 / 1024)
                        + "MB），已中止下载并清理临时文件。请改用体积更小的资源");
            } catch (java.net.http.HttpTimeoutException e) {
                deleteQuietly(target);
                return ToolResult.fail("下载超时，请稍后重试一次");
            } catch (IOException e) {
                deleteQuietly(target);
                log.warn("下载失败: userId={} url={} reason={}", userId, verdict.uri(), e.getMessage());
                return ToolResult.fail("下载失败（" + e.getMessage() + "），请检查链接是否可直接访问后重试");
            }

            long size = outcome.bytes();
            if (size <= 0 || !Files.isRegularFile(target)) {
                deleteQuietly(target);
                return ToolResult.fail("下载到的文件为空，请确认该链接是否指向真实文件");
            }
            // 双保险：落盘后再次确认文件仍在沙箱内
            if (!FileSignUtils.isInsideSandbox(sandboxRoot, target)) {
                deleteQuietly(target);
                log.error("下载落盘后沙箱校验失败，已删除: {}", target);
                return ToolResult.fail(ResultCode.PATH_TRAVERSAL_REJECTED.getMessage());
            }

            // ---------- 5. 落库（先 insert 拿 id，再回填带签名的 accessUrl） ----------
            // 先写入一个占位地址占住"NOT NULL"约束，insert 拿到自增 id 后再回填真实签名地址
            long expiresEpochSec = FileSignUtils.expiresAt(Duration.ofMinutes(
                    signExpireMinutes <= 0 ? 60 : signExpireMinutes));
            String placeholderUrl = FileSignUtils.buildAccessUrl(publicBaseUrl, signSecret, 0L,
                    userId, expiresEpochSec);

            AiFileRecord record = new AiFileRecord();
            record.setUserId(userId);
            record.setSessionId(sessionId);
            record.setFileType(inferFileType(ext));
            record.setSource(SOURCE_DOWNLOADED);
            record.setOriginalName(limit(fileName.trim(), MAX_NAME_LEN));
            // 存"相对沙箱根"的路径而不是绝对路径，理由见 PdfGenerateTool 的同名方法：
            // 绝对路径会把部署位置写死进数据库，换机器/换 sandbox-root 后历史记录全部失效。
            record.setStoragePath(toSandboxRelative(target));
            record.setAccessUrl(placeholderUrl);
            record.setFileSize(size);
            record.setContentHash(FileHashUtils.sha256OfFile(target));
            record.setExpireAt(LocalDateTime.now().plusMinutes(signExpireMinutes <= 0 ? 60 : signExpireMinutes));
            fileRecordMapper.insert(record);

            Long fileId = record.getId();
            if (fileId == null) {
                log.warn("文件记录插入后未取到自增 id，accessUrl 可能缺少真实 fileId: userId={} path={}",
                        userId, target);
                fileId = 0L;
            }
            String signedUrl = FileSignUtils.buildAccessUrl(publicBaseUrl, signSecret, fileId,
                    userId, expiresEpochSec);
            AiFileRecord patch = new AiFileRecord();
            patch.setId(fileId);
            patch.setAccessUrl(signedUrl);
            fileRecordMapper.updateById(patch);
            record.setAccessUrl(signedUrl);

            log.info("资源下载完成: userId={} fileId={} size={}B host={} path={}",
                    userId, fileId, size, verdict.host(), target);
            return ToolResult.ok(DownloadResult.builder()
                    .url(signedUrl)
                    .size(size)
                    .fileName(record.getOriginalName())
                    .build());

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            deleteQuietly(target);
            log.warn("资源下载被中断");
            return ToolResult.fail("下载被中断，请稍后重试");
        } catch (Exception e) {
            deleteQuietly(target);
            log.error("资源下载异常: url={} type={} reason={}", fileUrl, e.getClass().getSimpleName(), e.getMessage(), e);
            return ToolResult.fail("下载资源时发生异常（" + e.getClass().getSimpleName() + "），请稍后重试");
        }
    }

    // ========================================================================
    // 内部实现
    // ========================================================================

    /**
     * 计算沙箱内的目标路径并做路径穿越防护。
     *
     * <p>三道关：拒绝绝对路径、拒绝含 {@code ..} 的文件名、
     * {@code normalize()} 后必须仍在沙箱根之下。只做字符串 contains 检查
     * 会被 {@code a/../../b} 之类绕过，因此以归一化后的绝对路径前缀为准。
     *
     * @return 合法目标路径；非法返回 {@code null}
     */
    /**
     * 把沙箱内的绝对路径转成"相对沙箱根"的路径，用于落库。
     *
     * <p>意义是数据可移植：{@code app.file.sandbox-root} 在本机是 {@code ./data/files}、
     * 在容器里可能是 {@code /app/data/files}；若写绝对路径，换环境后历史记录全部指向失效路径。
     * 读取侧（{@code FileController.resolveInSandbox}）以当前沙箱根解析相对路径。
     */
    private String toSandboxRelative(Path target) {
        try {
            Path root = FileSignUtils.sandboxRoot(sandboxRoot);
            return root.relativize(target).toString().replace('\\', '/');
        } catch (Exception e) {
            return target.getFileName().toString();
        }
    }

    private Path resolveSandboxTarget(Long userId, String rawFileName) {
        String name = rawFileName == null ? "" : rawFileName.trim().replace('\\', '/');
        if (name.isEmpty()) {
            return null;
        }
        // 绝对路径（含 Windows 盘符、UNC、以 / 开头）直接拒绝
        if (name.startsWith("/") || name.matches("^[A-Za-z]:.*") || name.startsWith("//")) {
            return null;
        }
        // 任何一段是 ".." 即拒绝（不只看字面 ".."，避免 "…" 之类的近似绕过）
        for (String seg : name.split("/")) {
            if ("..".equals(seg) || ".".equals(seg)) {
                return null;
            }
        }
        String base = name.contains("/") ? name.substring(name.lastIndexOf('/') + 1) : name;
        if (base.isBlank()) {
            return null;
        }
        String safeName = FileSignUtils.sanitize(base, "resource", MAX_NAME_LEN);
        // 清洗后仍必须带扩展名（sanitize 不会删点，但截断可能截掉）
        if (FileSignUtils.extensionOf(safeName).isEmpty()) {
            return null;
        }

        Path root = FileSignUtils.sandboxRoot(sandboxRoot);
        Path dir = root.resolve(String.valueOf(userId)).normalize();
        Path target = dir.resolve(safeName).normalize();

        if (!dir.startsWith(root) || !target.startsWith(root) || !target.startsWith(dir)) {
            return null;
        }
        return target;
    }

    /** 扩展名 → 库表 file_type 取值（PDF/IMAGE/ARCHIVE/OTHER） */
    private String inferFileType(String ext) {
        return switch (ext) {
            case "png", "jpg", "jpeg", "gif", "webp", "bmp" -> "IMAGE";
            case "zip", "rar", "7z", "tar", "gz" -> "ARCHIVE";
            case "pdf" -> "PDF";
            default -> "OTHER";
        };
    }

    private void deleteQuietly(Path path) {
        if (path == null) {
            return;
        }
        try {
            Files.deleteIfExists(path);
        } catch (Exception e) {
            log.warn("清理半成品文件失败（请人工确认）: {} reason={}", path, e.getMessage());
        }
    }

    private String limit(String s, int max) {
        if (s == null) {
            return null;
        }
        return s.length() <= max ? s : s.substring(0, max);
    }
}
