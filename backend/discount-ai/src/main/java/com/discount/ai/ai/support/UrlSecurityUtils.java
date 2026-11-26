package com.discount.ai.ai.support;

import lombok.extern.slf4j.Slf4j;

import java.net.URI;
import java.util.List;
import java.util.Locale;

/**
 * URL 安全校验：域名白名单 + SSRF（内网地址）防护。
 *
 * <p><b>为什么抽成公共类</b>：{@code WebPageFetchTool}（抓网页）与
 * {@code ResourceDownloadTool}（下文件）面对的是同一类攻击面——
 * 模型给出的 URL 完全由对话内容决定，用户可以通过"帮我看看
 * http://127.0.0.1:8080/actuator/env 这个页面的内容"诱导服务端发起内网请求
 * （SSRF），或用 {@code file://} / 内网网段探测内网拓扑。
 * 两处各写一份实现必然会漏，因此在这里做成单一实现。
 *
 * <p><b>防护策略（全部为白名单/黑名单硬校验，不依赖 DNS 解析结果）</b>：
 * <ol>
 *   <li>只允许 {@code http}/{@code https}；</li>
 *   <li>拒绝非标准端口（只放行 80/443/未显式指定）；</li>
 *   <li>拒绝回环与内网地址：{@code localhost}/{@code 127.0.0.1}/{@code ::1}/
 *       {@code 0.0.0.0}、{@code 10.*}、{@code 192.168.*}、{@code 169.254.*}（云元数据）、
 *       {@code 172.16-31.*}、IPv6 的 {@code fc00::/7} 与 {@code fe80::/10}、{@code *.internal}；</li>
 *   <li>Host 必须命中调用方传入的白名单（等于或为其子域）。</li>
 * </ol>
 *
 * <p><b>已知边界</b>：这里不做 DNS 解析后再校验解析结果（会引入 TOCTOU 与额外耗时）。
 * 因此"公网域名解析到内网 IP"这类 DNS rebinding 场景不在本类防护范围内，
 * 生产环境应配合出网代理/网络策略（Egress 白名单）兜底。
 */
@Slf4j
public final class UrlSecurityUtils {

    private UrlSecurityUtils() {
    }

    /**
     * 校验结果。
     *
     * @param ok      是否通过
     * @param host    解析出的 host（已小写、已去端口）
     * @param uri     解析出的 URI
     * @param reason  不通过时的中文原因（可直接回给模型）
     */
    public record Verdict(boolean ok, String host, URI uri, String reason) {

        static Verdict pass(String host, URI uri) {
            return new Verdict(true, host, uri, null);
        }

        static Verdict reject(String reason) {
            return new Verdict(false, null, null, reason);
        }
    }

    /**
     * 完整校验：协议 + 端口 + 内网地址 + 域名白名单。
     *
     * @param rawUrl      模型给出的原始 URL
     * @param allowDomains 白名单（可为空表示不放行任何域名——安全默认）
     */
    public static Verdict verify(String rawUrl, List<String> allowDomains) {
        if (rawUrl == null || rawUrl.isBlank()) {
            return Verdict.reject("地址为空，请提供以 http:// 或 https:// 开头的完整链接");
        }
        String url = rawUrl.trim();

        // 1. 协议白名单：file://、jar://、gopher:// 等一律拒绝
        String lower = url.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            return Verdict.reject("仅支持 http:// 或 https:// 开头的地址");
        }

        // 2. 解析
        URI uri;
        try {
            uri = URI.create(url);
        } catch (Exception e) {
            return Verdict.reject("链接格式不合法，请检查后重试");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            return Verdict.reject("链接中缺少域名，请提供完整可访问的地址");
        }
        host = host.toLowerCase(Locale.ROOT);
        // IPv6 字面量形如 [::1]，host 已去掉方括号，但保险起见再处理一次
        host = host.replace("[", "").replace("]", "");

        // 3. 端口白名单：非标准端口往往是内网服务（如 :8080/:6379/:3306）
        int port = uri.getPort();
        if (port != -1 && port != 80 && port != 443) {
            return Verdict.reject("仅允许访问标准端口（80/443），当前端口 " + port + " 不被允许");
        }

        // 4. SSRF：内网/回环/链路本地地址
        if (isInternalHost(host)) {
            log.warn("SSRF 拦截：拒绝访问内网地址 host={} url={}", host, url);
            return Verdict.reject("出于安全考虑，不允许访问内网地址（" + host + "）");
        }

        // 5. 域名白名单（等于白名单项，或为其子域）
        if (!domainAllowed(host, allowDomains)) {
            log.warn("域名白名单拦截：host={} 不在白名单 {} 内", host, allowDomains);
            return Verdict.reject("该域名不在允许访问的白名单内（" + host + "）。"
                    + "请改用站内数据作答，或告知用户该站点暂不支持抓取");
        }
        return Verdict.pass(host, uri);
    }

    /** 域名白名单匹配：等于白名单项，或以 {@code .白名单项} 结尾 */
    public static boolean domainAllowed(String host, List<String> allowDomains) {
        if (host == null || allowDomains == null || allowDomains.isEmpty()) {
            return false;
        }
        String h = host.toLowerCase(Locale.ROOT);
        for (String domain : allowDomains) {
            if (domain == null || domain.isBlank()) {
                continue;
            }
            String d = domain.trim().toLowerCase(Locale.ROOT);
            // 允许配置里写 "https://taobao.com" 这种形式，取其中的 host 部分
            if (d.contains("/")) {
                try {
                    String parsed = URI.create(d.contains("://") ? d : "http://" + d).getHost();
                    if (parsed != null) {
                        d = parsed.toLowerCase(Locale.ROOT);
                    }
                } catch (Exception ignore) {
                    // 解析不出来就按字面量比对
                }
            }
            d = d.replace("[", "").replace("]", "");
            if (h.equals(d) || h.endsWith("." + d)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 是否内网/回环/链路本地地址。
     *
     * <p>刻意<b>不</b>调用 {@code InetAddress.getByName}：那会触发 DNS 解析
     * （既慢又可能被 DNS rebinding 利用）。这里只做字面量判断，配合网络层出网策略兜底。
     */
    public static boolean isInternalHost(String host) {
        if (host == null || host.isBlank()) {
            return true;
        }
        String h = host.toLowerCase(Locale.ROOT).replace("[", "").replace("]", "");

        // 域名形式的内网标识
        if (h.equals("localhost") || h.endsWith(".localhost")
                || h.endsWith(".local") || h.endsWith(".internal") || h.endsWith(".lan")) {
            return true;
        }
        // 无点号的裸主机名（如 "intranet"）无法用白名单确认为公网，直接拒绝
        if (!h.contains(".") && !h.contains(":")) {
            return true;
        }

        // IPv6
        if (h.contains(":")) {
            if (h.equals("::1") || h.equals("::") || h.startsWith("fe80")
                    || h.startsWith("fc") || h.startsWith("fd")) {
                return true;
            }
            // IPv4-mapped IPv6（::ffff:127.0.0.1）
            int idx = h.lastIndexOf(':');
            if (idx >= 0 && idx < h.length() - 1) {
                String tail = h.substring(idx + 1);
                if (tail.contains(".")) {
                    return isInternalHost(tail);
                }
            }
            return false;
        }

        // IPv4
        String[] parts = h.split("\\.");
        if (parts.length != 4) {
            return false;
        }
        int a = octet(parts[0]);
        int b = octet(parts[1]);
        if (a < 0 || b < 0 || octet(parts[2]) < 0 || octet(parts[3]) < 0) {
            return false;
        }
        if (a == 0 || a == 10 || a == 127) {
            return true;                        // 0.0.0.0/8、10/8、回环
        }
        if (a == 169 && b == 254) {
            return true;                        // 链路本地 / 云元数据 169.254.169.254
        }
        if (a == 172 && b >= 16 && b <= 31) {
            return true;                        // 172.16/12
        }
        if (a == 192 && b == 168) {
            return true;                        // 192.168/16
        }
        return a == 100 && b >= 64 && b <= 127; // 运营商级 NAT 100.64/10
    }

    private static int octet(String s) {
        try {
            int v = Integer.parseInt(s);
            return (v >= 0 && v <= 255) ? v : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
