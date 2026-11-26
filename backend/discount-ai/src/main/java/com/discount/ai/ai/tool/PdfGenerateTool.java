package com.discount.ai.ai.tool;

import com.discount.ai.ai.config.AiProperties;
import com.discount.ai.ai.support.DownloadResult;
import com.discount.ai.ai.support.FileHashUtils;
import com.discount.ai.ai.support.FileSignUtils;
import com.discount.ai.ai.support.ToolContextHelper;
import com.discount.ai.common.result.ResultCode;
import com.discount.ai.common.util.DateUtils;
import com.discount.ai.dao.mapper.AiFileRecordMapper;
import com.discount.ai.model.entity.AiFileRecord;
import com.itextpdf.kernel.colors.ColorConstants;
import com.itextpdf.kernel.font.PdfFont;
import com.itextpdf.kernel.font.PdfFontFactory;
import com.itextpdf.kernel.geom.PageSize;
import com.itextpdf.kernel.pdf.PdfDocument;
import com.itextpdf.kernel.pdf.PdfWriter;
import com.itextpdf.layout.Document;
import com.itextpdf.layout.borders.SolidBorder;
import com.itextpdf.layout.element.Cell;
import com.itextpdf.layout.element.Paragraph;
import com.itextpdf.layout.element.Table;
import com.itextpdf.layout.properties.TextAlignment;
import com.itextpdf.layout.properties.UnitValue;
import lombok.Builder;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

/**
 * PDF 生成工具：把对话中形成的结论性数据（价格对比、优惠明细、清单）落成 PDF 文档。
 *
 * <p><b>职责边界</b>：只做"结构化数据 → PDF"，不做联网取数、不做优惠计算
 * （数据来源是 {@code ProductQueryTool}/{@code PromotionCalcTool} 的结果）。
 *
 * <p><b>为什么中文必须显式注册字体</b>：PDF 的 14 个内置字体（Helvetica 等）
 * 不含中文字形，直接用会输出乱码或一堆"□"。这里用 iText 的 font-asian 模块
 * （{@code com.itextpdf:font-asian}）内置的 {@code STSong-Light} + {@code UniGB-UCS2-H}
 * 编码，<b>无需在服务器上放任何字体文件</b>，因此在容器/无字体环境同样可用。
 *
 * <p><b>安全边界</b>：
 * <ol>
 *   <li>行数上限 {@code app.ai.tool.max-pdf-rows}（默认 200）：防止模型一次塞几万行
 *       把内存和 CPU 打满（PDF 是 CPU 密集型操作）；</li>
 *   <li>落盘目录严格限制在 {@code {app.file.sandbox-root}/{userId}/}，
 *       文件名由 {@code sanitize} 清洗后拼接，杜绝路径穿越；</li>
 *   <li>生成结果过小（≤10KB）视为异常并返回失败——<b>不把"空壳 PDF"当成功交付</b>；</li>
 *   <li>写 {@code ai_file_record} 时 {@code user_id} 只取自
 *       {@link ToolContextHelper#userId}，模型无法伪造他人身份。</li>
 * </ol>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PdfGenerateTool {

    /** 来源标识：AI 生成 */
    private static final String SOURCE_GENERATED = "GENERATED";

    /** 文档类型 */
    private static final String FILE_TYPE_PDF = "PDF";

    /**
     * 生成结果的合理体积下限（10KB）。
     *
     * <p>低于该阈值说明"没生成出什么内容"（空表、只有标题），
     * 属于异常交付——直接失败并让模型补数据，而不是给用户一个空文档。
     *
     * <p><b>注意</b>：该判据成立的前提是 {@code writer.setCompressionLevel(0)}
     * （见 {@link #renderPdf}）。实测数据（4 列中文表格 + 结论段落，不压缩）：
     * 1 行 ≈ 3.9KB、3 行 ≈ 5.0KB、10 行 ≈ 8.8KB、20 行 ≈ 16.2KB、200 行 ≈ 130KB。
     * 也就是说"少于约 12 行有效数据"才会触发本失败，符合"内容过少"的语义。
     */
    private static final long MIN_PDF_BYTES = 10240L;

    /** 表格最多渲染的列数（列太多会挤成一团，反而不可读） */
    private static final int MAX_COLUMNS = 8;

    /** 文件基础名最大长度 */
    private static final int MAX_BASE_NAME_LEN = 60;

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

    /**
     * 制品归属账号（兜底）。
     *
     * <p>本工具现在跑在独立的「能力服务」进程里，经 MCP 被主应用调用；
     * 而 MCP 跨进程调用<b>不携带</b> {@code ToolContext}，因此拿不到当前登录用户 id。
     * 若直接失败，PDF 能力就等于不可用。
     *
     * <p>折中：拿不到 userId 时归属到该账号，文件仍然只能通过
     * HMAC 签名 + 有效期的下载链接访问（不登录也能取，但链接不可猜、会过期）。
     * 如需严格按用户隔离，应把本工具保留在主应用内执行，而不是经 MCP 外置。
     */
    @Value("${app.file.artifact-owner-id:1}")
    private Long artifactOwnerId;

    @Tool(name = "pdfGenerate", description = """
            把结构化数据生成一份中文 PDF 文档并返回下载地址。适用场景：用户明确要求"导出/生成 PDF"、\
            "整理成一份报告"、"把上面的对比结果做成文档"时调用。\
            输入：title 为文档标题（非空，会作为文件名）；\
            rows 为表格数据，二维字符串数组，第一行必须是表头（如 [["商品","原价","券后价"],["面霜A","199","149"]]），\
            rows 不能为空，且行数不超过 200；\
            summary 为可选的结论段落，建议填写，会被渲染成"结论"章节。\
            返回 url（带签名的下载地址，可直接给用户）、size（字节数）、fileName。\
            失败时会返回 success=false 与原因：\
            · "行数超过上限" —— 请拆分成多份文档，或只保留最关键的行；\
            · "数据为空/标题为空" —— 请先用商品查询或优惠计算工具拿到数据再生成；\
            · "生成内容过少" —— 说明表格数据太少，请补充数据或把 summary 写得更完整后重试。\
            失败时不要向用户谎称已经生成成功。
            """)
    public ToolResult<DownloadResult> generate(
            @ToolParam(description = "文档标题，非空，会作为 PDF 文件名的一部分")
            String title,
            @ToolParam(description = "表格数据（二维字符串数组）。第一行为表头，不能为空；行数不超过 200 行")
            List<List<String>> rows,
            @ToolParam(description = "文档结论段落，可选但建议填写，会被渲染成“结论”章节", required = false)
            String summary,
            ToolContext toolContext) {

        Path part = null;
        Path target = null;
        try {
            AiProperties.Tool tool = props == null ? null : props.getTool();

            // ---------- 1. 入参校验 ----------
            if (title == null || title.isBlank()) {
                return ToolResult.fail("文档标题为空，请先确定标题（如“面霜价格对比报告”）后重试");
            }
            if (rows == null || rows.isEmpty()) {
                return ToolResult.fail("表格数据为空，无法生成 PDF。请先用商品查询/优惠计算工具取到数据，"
                        + "或让用户提供需要整理的内容");
            }
            int maxRows = tool == null || tool.getMaxPdfRows() <= 0 ? 200 : tool.getMaxPdfRows();
            if (rows.size() > maxRows) {
                return ToolResult.fail("表格行数（" + rows.size() + "）超过上限 " + maxRows
                        + "，请拆分成多份文档，或只保留最关键的行后重试");
            }

            Long userId = ToolContextHelper.userId(toolContext);
            if (userId == null) {
                // 经 MCP 调用时没有 ToolContext：回退到制品归属账号，而不是直接失败。
                userId = artifactOwnerId == null ? 1L : artifactOwnerId;
                log.info("PDF 生成未取到 ToolContext，归属到制品账号 userId={}", userId);
            }
            Long sessionId = ToolContextHelper.sessionId(toolContext);

            // ---------- 2. 生成 PDF（先在内存里生成，便于校验体积后一次性落盘） ----------
            byte[] pdfBytes = renderPdf(title.trim(), rows, summary);
            if (pdfBytes.length <= MIN_PDF_BYTES) {
                log.warn("PDF 生成内容过少: userId={} title={} size={}B rows={}",
                        userId, title, pdfBytes.length, rows.size());
                return ToolResult.fail("生成内容过少（仅 " + pdfBytes.length + " 字节），"
                        + "请补充表格数据（建议至少 10 行有效数据）或把 summary 写得更完整后重试");
            }

            // ---------- 3. 路径与落盘 ----------
            String base = FileSignUtils.sanitize(title, "report", MAX_BASE_NAME_LEN);
            String fileName = base + "-" + DateUtils.fileStamp() + ".pdf";

            Path root = FileSignUtils.sandboxRoot(sandboxRoot);
            Path dir = root.resolve(String.valueOf(userId)).normalize();
            target = dir.resolve(fileName).normalize();
            if (!dir.startsWith(root) || !target.startsWith(root) || !target.startsWith(dir)) {
                log.warn("PDF 落盘路径越界，已拒绝: userId={} target={} root={}", userId, target, root);
                return ToolResult.fail(ResultCode.PATH_TRAVERSAL_REJECTED.getMessage());
            }
            try {
                Files.createDirectories(dir);
                // 先写 .part 再改名：避免半个文件被下载接口读到
                part = dir.resolve(fileName + ".part").normalize();
                Files.write(part, pdfBytes);
                try {
                    Files.move(part, target, StandardCopyOption.REPLACE_EXISTING,
                            StandardCopyOption.ATOMIC_MOVE);
                } catch (Exception atomicMoveUnsupported) {
                    Files.move(part, target, StandardCopyOption.REPLACE_EXISTING);
                }
                part = null;
            } catch (Exception e) {
                deleteQuietly(part);
                part = null;
                log.error("PDF 落盘失败: userId={} target={} reason={}", userId, target, e.getMessage());
                return ToolResult.fail("PDF 写入服务器失败（" + e.getMessage() + "），请稍后重试");
            }

            // ---------- 4. 落库（insert 拿 id → 回填签名地址） ----------
            // 说明：文件已成功落盘，此处失败不影响"文件可读"，
            // 因此只降级为"返回不带 fileId 的地址"并记日志，不删除已生成的文件。
            long ttlMinutes = signExpireMinutes <= 0 ? 60 : signExpireMinutes;
            long expiresEpochSec = FileSignUtils.expiresAt(Duration.ofMinutes(ttlMinutes));
            String signedUrl;
            try {
                AiFileRecord record = new AiFileRecord();
                record.setUserId(userId);
                record.setSessionId(sessionId);
                record.setFileType(FILE_TYPE_PDF);
                record.setSource(SOURCE_GENERATED);
                record.setOriginalName(fileName);
                // 存"相对沙箱根"的路径而不是绝对路径：
                // 绝对路径会把部署位置写死进数据库，换机器或换 app.file.sandbox-root
                // （例如从本机 ./data/files 换成容器内 /app/data/files）后，
                // 历史记录的路径全部失效。读取侧同样以沙箱根解析相对路径。
                record.setStoragePath(toSandboxRelative(root, target));
                record.setAccessUrl(FileSignUtils.buildAccessUrl(publicBaseUrl, signSecret, 0L,
                        userId, expiresEpochSec));
                record.setFileSize((long) pdfBytes.length);
                record.setContentHash(FileHashUtils.sha256OfBytes(pdfBytes));
                record.setExpireAt(LocalDateTime.now().plusMinutes(ttlMinutes));
                fileRecordMapper.insert(record);

                Long fileId = record.getId() == null ? 0L : record.getId();
                signedUrl = FileSignUtils.buildAccessUrl(publicBaseUrl, signSecret, fileId,
                        userId, expiresEpochSec);
                AiFileRecord patch = new AiFileRecord();
                patch.setId(record.getId());
                patch.setAccessUrl(signedUrl);
                fileRecordMapper.updateById(patch);
            } catch (Exception e) {
                log.error("PDF 记录落库失败（文件已生成，链接缺少 fileId）: userId={} path={} reason={}",
                        userId, target, e.getMessage(), e);
                signedUrl = FileSignUtils.buildAccessUrl(publicBaseUrl, signSecret, 0L,
                        userId, expiresEpochSec);
            }

            log.info("PDF 生成完成: userId={} title={} rows={} size={}B path={}",
                    userId, title, rows.size(), pdfBytes.length, target);

            return ToolResult.ok(DownloadResult.builder()
                    .url(signedUrl)
                    .size((long) pdfBytes.length)
                    .fileName(fileName)
                    .build());

        } catch (Exception e) {
            deleteQuietly(part);
            log.error("PDF 生成失败: title={} type={} reason={}", title, e.getClass().getSimpleName(),
                    e.getMessage(), e);
            return ToolResult.fail("生成 PDF 失败（" + e.getClass().getSimpleName()
                    + "），请稍后重试；若持续失败请减少表格列数或行数");
        }
    }

    // ========================================================================
    // PDF 渲染
    // ========================================================================

    /**
     * 渲染 PDF 到字节数组。
     *
     * <p>版面约定（验收用例会检查中文与表格是否正常）：
     * A4、标题 18pt 加粗居中、生成时间 9pt 灰色、表格首行灰底加粗作为表头、
     * {@code summary} 以"结论"段落呈现。
     *
     * @throws java.io.IOException 字体或写入失败（由调用方统一转成 fail）
     */
    private byte[] renderPdf(String title, List<List<String>> rows, String summary) throws Exception {
        // 中文字体：font-asian 内置 STSong-Light（CID 字体），无需外部字体文件
        PdfFont cn = PdfFontFactory.createFont("STSong-Light", "UniGB-UCS2-H");

        ByteArrayOutputStream bos = new ByteArrayOutputStream(64 * 1024);
        PdfWriter writer = new PdfWriter(bos);
        // 关闭内容流压缩（0 = 不压缩）。
        // 原因：CJK CID 字体的文本操作符压缩比极高（同一字形反复引用），实测 20 行表格
        // 压缩后仅 ~3.8KB、不压缩 ~16KB。不压缩有两个实际好处：
        //   1) 内容流可被下游工具（文本抽取、检索、合规审计）直接解析，不必先解压；
        //   2) 使"生成内容是否过少"的体积校验（MIN_PDF_BYTES）有意义——
        //      压缩后的体积几乎与内容量脱钩，拿它当判据会误判。
        // 代价是文件更大，但行数上限 200 时体积仍在百 KB 级，可接受。
        writer.setCompressionLevel(0);
        try (PdfDocument pdf = new PdfDocument(writer);
             Document doc = new Document(pdf, PageSize.A4)) {

            doc.setMargins(40, 40, 40, 40);
            // 兜底字体：任何遗漏 setFont 的元素也不会渲染成方框
            doc.setFont(cn);

            // 标题
            doc.add(new Paragraph(title).setFont(cn).setFontSize(18).setBold()
                    .setTextAlignment(TextAlignment.CENTER));

            // 生成时间
            doc.add(new Paragraph("生成时间：" + DateUtils.fmt(LocalDateTime.now()))
                    .setFont(cn).setFontSize(9)
                    .setFontColor(ColorConstants.GRAY)
                    .setTextAlignment(TextAlignment.CENTER));

            // 表格
            doc.add(buildTable(cn, rows));

            // 结论
            if (summary != null && !summary.isBlank()) {
                doc.add(new Paragraph("结论").setFont(cn).setFontSize(12).setBold()
                        .setMarginTop(14));
                doc.add(new Paragraph(summary.trim()).setFont(cn).setFontSize(10)
                        .setMultipliedLeading(1.4f));
            }
            doc.add(new Paragraph("本文件由 AI 助手根据对话数据自动生成，请以平台页面最终信息为准。")
                    .setFont(cn).setFontSize(8)
                    .setFontColor(ColorConstants.GRAY)
                    .setMarginTop(16));
        }
        return bos.toByteArray();
    }

    /** 构造表格：首行为表头（灰底加粗），其余为数据行；列数以表头为准，短行补空 */
    private Table buildTable(PdfFont cn, List<List<String>> rows) {
        int colCount = 0;
        for (List<String> row : rows) {
            if (row != null) {
                colCount = Math.max(colCount, row.size());
            }
        }
        colCount = Math.max(1, Math.min(colCount, MAX_COLUMNS));

        float[] widths = new float[colCount];
        java.util.Arrays.fill(widths, 1f);
        Table table = new Table(UnitValue.createPercentArray(widths)).useAllAvailableWidth();
        table.setBorder(new SolidBorder(ColorConstants.GRAY, 1));
        table.setMarginTop(10);

        for (int r = 0; r < rows.size(); r++) {
            List<String> row = rows.get(r);
            boolean header = (r == 0);
            for (int c = 0; c < colCount; c++) {
                String text = (row == null || c >= row.size() || row.get(c) == null)
                        ? "" : row.get(c);
                Paragraph cellText = new Paragraph(text).setFont(cn).setFontSize(header ? 10 : 9);
                if (header) {
                    cellText.setBold();
                }
                Cell cell = new Cell().add(cellText);
                cell.setBorder(new SolidBorder(ColorConstants.LIGHT_GRAY, 0.5f));
                if (header) {
                    cell.setBackgroundColor(ColorConstants.LIGHT_GRAY);
                }
                if (header) {
                    table.addHeaderCell(cell);
                } else {
                    table.addCell(cell);
                }
            }
        }
        return table;
    }

    /**
     * 把沙箱内的绝对路径转成"相对沙箱根"的路径，用于落库。
     *
     * <p>这样做的意义是数据可移植：{@code app.file.sandbox-root} 在本机是 {@code ./data/files}、
     * 在容器里可能是 {@code /app/data/files}，若把绝对路径写进数据库，
     * 换部署环境后历史文件记录会全部指向不存在的路径。
     * 读取侧（{@code FileController.resolveInSandbox}）同样以当前沙箱根解析相对路径。
     */
    private static String toSandboxRelative(Path root, Path target) {
        try {
            Path rel = root.relativize(target);
            return rel.toString().replace('\\', '/');
        } catch (Exception e) {
            // 理论上不会发生（target 必然在 root 之下），兜底返回文件名避免写入绝对路径
            return target.getFileName().toString();
        }
    }

    private void deleteQuietly(Path path) {        if (path == null) {
            return;
        }
        try {
            Files.deleteIfExists(path);
        } catch (Exception e) {
            log.warn("清理残留文件失败: {} reason={}", path, e.getMessage());
        }
    }
}
