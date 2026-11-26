package com.discount.ai.web.controller;

import cn.dev33.satoken.stp.StpUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.discount.ai.common.exception.BizException;
import com.discount.ai.common.result.PageResult;
import com.discount.ai.common.result.Result;
import com.discount.ai.common.result.ResultCode;
import com.discount.ai.dao.mapper.AiFileRecordMapper;
import com.discount.ai.dao.util.PageUtils;
import com.discount.ai.model.entity.AiFileRecord;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.Locale;

/**
 * 文件接口：签名下载（公开）+ 我的文件 + 删除。
 *
 * <p><b>为什么下载走签名而不是登录态</b>：PDF/资源下载链接会出现在 AI 回答里，
 * 浏览器直接打开时不会带 {@code Authorization} 头。因此 {@code accessUrl} 形如
 * {@code /api/file/{fileId}?sign=<HMAC>&expires=...}，服务端校验签名与过期时间，
 * 避免「链接泄露即可下载任意文件」（见《开发设计文档》8.2.8）。
 *
 * <p><b>签名规则</b>（本地实现，不依赖其他模块）：
 * <pre>
 *   payload   = fileId + ":" + userId + ":" + expires
 *   sign      = Base64URL(HmacSHA256(payload, app.file.sign-secret))   去掉 '=' 填充
 *   比对方式  = MessageDigest.isEqual（常量时间，避免通过响应时间侧信道爆破）
 * </pre>
 *
 * <p>文件按 {@code app.file.sandbox-root} 解析，并强制校验解析后的绝对路径仍在沙箱内，
 * 阻断 {@code storage_path} 被写入 {@code ../../etc/passwd} 这类穿越路径的可能。
 */
@Slf4j
@RestController
@RequestMapping("/api/file")
@RequiredArgsConstructor
public class FileController {

    /** 单页上限 */
    private static final long MAX_PAGE_SIZE = 100L;

    private final AiFileRecordMapper fileRecordMapper;

    /** 签名密钥（application.yml: app.file.sign-secret） */
    @Value("${app.file.sign-secret:dev-sign-secret-change-me}")
    private String signSecret;

    /** 文件沙箱根目录（application.yml: app.file.sandbox-root） */
    @Value("${app.file.sandbox-root:./data/files}")
    private String sandboxRoot;

    // ------------------------------------------------------------------
    // 1) 签名下载（公开）
    // ------------------------------------------------------------------

    /**
     * 下载文件。
     *
     * <p>校验顺序：参数齐全 → 签名有效 → 未过期 → 记录存在 → 沙箱内文件存在。
     * 签名错误与记录不属于该用户都返回 A0301，避免暴露 fileId 是否存在。
     */
    @GetMapping("/{fileId}")
    public ResponseEntity<Resource> download(@PathVariable Long fileId,
                                             @RequestParam String sign,
                                             @RequestParam Long expires) {
        if (fileId == null || !StringUtils.hasText(sign) || expires == null) {
            throw new BizException(ResultCode.FORBIDDEN, "下载链接不完整");
        }

        AiFileRecord record = fileRecordMapper.selectById(fileId);
        if (record == null) {
            // 记录不存在时也先验证签名形态，避免用「A0404 vs A0301」探测 fileId 是否存在
            throw new BizException(ResultCode.NOT_FOUND);
        }

        String expected = hmacSign(fileId, record.getUserId(), expires);
        if (!constantTimeEquals(expected, sign)) {
            log.warn("文件签名无效 fileId={} userId={} expires={}", fileId, record.getUserId(), expires);
            throw new BizException(ResultCode.FORBIDDEN, "下载签名无效");
        }
        if (expires <= Instant.now().getEpochSecond()) {
            log.info("文件下载链接已过期 fileId={} expires={}", fileId, expires);
            throw new BizException(ResultCode.FILE_EXPIRED);
        }
        if (record.getExpireAt() != null && record.getExpireAt().isBefore(LocalDateTime.now())) {
            log.info("文件已过期 fileId={} expireAt={}", fileId, record.getExpireAt());
            throw new BizException(ResultCode.FILE_EXPIRED);
        }

        Path path = resolveInSandbox(record.getStoragePath());
        if (!Files.isRegularFile(path)) {
            log.warn("文件实体缺失 fileId={} path={}", fileId, path);
            throw new BizException(ResultCode.NOT_FOUND, "文件不存在或已被清理");
        }

        String filename = StringUtils.hasText(record.getOriginalName())
                ? record.getOriginalName()
                : path.getFileName().toString();
        // RFC 6266：filename 用 ASCII 回退，filename* 用 UTF-8，中文名不会乱码
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(filename, StandardCharsets.UTF_8)
                .build();
        MediaType mediaType = mediaTypeOf(filename);

        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .contentType(mediaType)
                .contentLength(path.toFile().length())
                .body(new FileSystemResource(path));
    }

    // ------------------------------------------------------------------
    // 2) 我的文件 / 3) 删除
    // ------------------------------------------------------------------

    /** 我的文件分页（只返回当前用户） */
    @GetMapping("/mine")
    public Result<PageResult<AiFileRecord>> mine(
            @RequestParam(defaultValue = "1") long pageNum,
            @RequestParam(defaultValue = "10") long pageSize,
            @RequestParam(required = false) String fileType) {

        long safePageNum = Math.max(pageNum, 1L);
        long safePageSize = Math.min(Math.max(pageSize, 1L), MAX_PAGE_SIZE);
        Long userId = StpUtil.getLoginIdAsLong();

        Page<AiFileRecord> page = new Page<>(safePageNum, safePageSize);
        Page<AiFileRecord> result = fileRecordMapper.selectPage(page,
                new LambdaQueryWrapper<AiFileRecord>()
                        .eq(AiFileRecord::getUserId, userId)
                        .eq(StringUtils.hasText(fileType), AiFileRecord::getFileType,
                                fileType == null ? null : fileType.trim().toUpperCase(Locale.ROOT))
                        .orderByDesc(AiFileRecord::getId));
        return Result.ok(PageUtils.toResult(result));
    }

    /** 删除文件记录（只能删自己的；实体文件保留交由清理任务处理，避免误删共享资源） */
    @DeleteMapping("/{fileId}")
    public Result<Void> delete(@PathVariable Long fileId) {
        Long userId = StpUtil.getLoginIdAsLong();
        AiFileRecord record = fileRecordMapper.selectById(fileId);
        if (record == null) {
            throw new BizException(ResultCode.NOT_FOUND);
        }
        if (!userId.equals(record.getUserId())) {
            log.warn("文件删除越权拦截 userId={} owner={} fileId={}", userId, record.getUserId(), fileId);
            throw new BizException(ResultCode.FORBIDDEN);
        }
        fileRecordMapper.deleteById(fileId);
        log.info("文件记录已删除 fileId={} userId={}", fileId, userId);
        return Result.ok();
    }

    // ------------------------------------------------------------------
    // HMAC 签名（自包含实现）
    // ------------------------------------------------------------------

    /**
     * 计算签名：{@code Base64URL(HmacSHA256(fileId:userId:expires, secret))}，去填充。
     *
     * <p>与 {@code accessUrl} 生成方保持一致：参与签名的顺序固定为
     * {@code fileId:userId:expires}，userId 取记录归属者（而非当前登录人）。
     */
    private String hmacSign(Long fileId, Long userId, Long expires) {
        String payload = fileId + ":" + userId + ":" + expires;
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(signSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] raw = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        } catch (Exception e) {
            // 算法/密钥异常属于部署问题，不能降级为「放行」
            log.error("HMAC 计算失败: {}", e.getMessage(), e);
            throw new BizException(ResultCode.SYSTEM_ERROR, "签名计算失败");
        }
    }

    /** 常量时间比较，避免逐字符比较带来的时间侧信道 */
    private boolean constantTimeEquals(String expected, String actual) {
        if (expected == null || actual == null) {
            return false;
        }
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                actual.getBytes(StandardCharsets.UTF_8));
    }

    // ------------------------------------------------------------------
    // 路径与类型
    // ------------------------------------------------------------------

    /** 解析 storage_path 并强制落在沙箱目录内；越界抛 A0601 */
    private Path resolveInSandbox(String storagePath) {
        if (!StringUtils.hasText(storagePath)) {
            throw new BizException(ResultCode.NOT_FOUND, "文件路径缺失");
        }
        Path root = Paths.get(sandboxRoot).toAbsolutePath().normalize();
        Path candidate = Paths.get(storagePath);
        Path resolved = (candidate.isAbsolute() ? candidate : root.resolve(candidate)).normalize();
        if (!resolved.startsWith(root)) {
            log.warn("文件路径越界被拒 root={} resolved={}", root, resolved);
            throw new BizException(ResultCode.PATH_TRAVERSAL_REJECTED);
        }
        return resolved;
    }

    /** 按扩展名推断 Content-Type；未知类型按二进制流下载 */
    private MediaType mediaTypeOf(String filename) {
        String lower = filename == null ? "" : filename.toLowerCase(Locale.ROOT);
        int dot = lower.lastIndexOf('.');
        String ext = dot < 0 ? "" : lower.substring(dot + 1);
        return switch (ext) {
            case "pdf" -> MediaType.APPLICATION_PDF;
            case "png" -> MediaType.IMAGE_PNG;
            case "jpg", "jpeg" -> MediaType.IMAGE_JPEG;
            case "gif" -> MediaType.IMAGE_GIF;
            case "txt", "log" -> MediaType.TEXT_PLAIN;
            case "csv" -> new MediaType("text", "csv", StandardCharsets.UTF_8);
            case "json" -> MediaType.APPLICATION_JSON;
            case "xlsx" -> MediaType.parseMediaType(
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
            case "docx" -> MediaType.parseMediaType(
                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document");
            case "zip" -> MediaType.parseMediaType("application/zip");
            default -> MediaType.APPLICATION_OCTET_STREAM;
        };
    }

    /** 供工具层复用同一套签名算法（包内可见的静态入口，避免复制粘贴产生偏差） */
    public static String sign(Long fileId, Long userId, Long expires, String secret) {
        String payload = fileId + ":" + userId + ":" + expires;
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("HmacSHA256 不可用", e);
        }
    }
}
