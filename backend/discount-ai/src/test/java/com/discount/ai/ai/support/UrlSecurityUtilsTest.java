package com.discount.ai.ai.support;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 工具侧 URL 安全校验单元测试（对应矩阵 S4-3 与文档 7.5.2/7.5.3）。
 *
 * <p>这些用例覆盖 SSRF 与域名白名单绕过手法：后缀伪装（{@code taobao.com.evil.com}）、
 * 内网地址（含云元数据地址 169.254.169.254）、非常规端口、协议降级。
 * 它们是"AI 工具能否被诱导去打内网"的最后一道闸门，必须有回归保护。
 */
class UrlSecurityUtilsTest {

    private static final List<String> ALLOW = List.of("taobao.com", "jd.com", "wikipedia.org");

    @Nested
    @DisplayName("合法 URL 应放行")
    class Allowed {

        @Test
        @DisplayName("白名单域名精确匹配")
        void exactMatch() {
            assertTrue(UrlSecurityUtils.verify("https://taobao.com/item", ALLOW).ok());
            assertTrue(UrlSecurityUtils.verify("https://jd.com/x", ALLOW).ok());
        }

        @Test
        @DisplayName("子域名放行（后缀匹配且带点）")
        void subdomain() {
            assertTrue(UrlSecurityUtils.verify("https://item.taobao.com/p?id=1", ALLOW).ok());
            assertTrue(UrlSecurityUtils.verify("https://a.b.wikipedia.org/x", ALLOW).ok());
        }

        @Test
        @DisplayName("http 与 https 均可")
        void bothSchemes() {
            assertTrue(UrlSecurityUtils.verify("http://jd.com/x", ALLOW).ok());
            assertTrue(UrlSecurityUtils.verify("https://jd.com/x", ALLOW).ok());
        }
    }

    @Nested
    @DisplayName("域名伪装应拒绝")
    class DomainSpoofing {

        @Test
        @DisplayName("taobao.com.evil.com 不得因后缀包含而放行")
        void suffixSpoofRejected() {
            assertFalse(UrlSecurityUtils.verify("https://taobao.com.evil.com/x", ALLOW).ok());
            assertFalse(UrlSecurityUtils.domainAllowed("taobao.com.evil.com", ALLOW));
        }

        @Test
        @DisplayName("faketaobao.com 不得放行")
        void prefixSpoofRejected() {
            assertFalse(UrlSecurityUtils.verify("https://faketaobao.com/x", ALLOW).ok());
        }

        @Test
        @DisplayName("非白名单域名拒绝")
        void notInAllowList() {
            assertFalse(UrlSecurityUtils.verify("https://example.com/x", ALLOW).ok());
        }
    }

    @Nested
    @DisplayName("SSRF：内网地址必须拒绝")
    class Ssrf {

        @Test
        @DisplayName("本地回环")
        void loopback() {
            assertTrue(UrlSecurityUtils.isInternalHost("localhost"));
            assertTrue(UrlSecurityUtils.isInternalHost("127.0.0.1"));
            assertTrue(UrlSecurityUtils.isInternalHost("::1"));
        }

        @Test
        @DisplayName("私有网段")
        void privateRanges() {
            assertTrue(UrlSecurityUtils.isInternalHost("10.0.0.5"));
            assertTrue(UrlSecurityUtils.isInternalHost("192.168.1.1"));
            assertTrue(UrlSecurityUtils.isInternalHost("172.16.0.1"));
            assertTrue(UrlSecurityUtils.isInternalHost("172.31.255.254"));
        }

        @Test
        @DisplayName("云元数据地址 169.254.169.254（SSRF 的经典目标）")
        void cloudMetadata() {
            assertTrue(UrlSecurityUtils.isInternalHost("169.254.169.254"),
                    "该地址可读取云主机凭证，必须拒绝");
        }

        @Test
        @DisplayName("公网地址不误判为内网")
        void publicHostNotInternal() {
            assertFalse(UrlSecurityUtils.isInternalHost("taobao.com"));
            assertFalse(UrlSecurityUtils.isInternalHost("8.8.8.8"));
        }
    }

    @Nested
    @DisplayName("协议与端口限制")
    class SchemeAndPort {

        @Test
        @DisplayName("非 http/https 协议拒绝（防 file:// 与 gopher://）")
        void nonHttpSchemeRejected() {
            assertFalse(UrlSecurityUtils.verify("file:///etc/passwd", ALLOW).ok());
            assertFalse(UrlSecurityUtils.verify("gopher://jd.com/", ALLOW).ok());
            assertFalse(UrlSecurityUtils.verify("ftp://jd.com/", ALLOW).ok());
        }

        @Test
        @DisplayName("非常规端口拒绝")
        void unusualPortRejected() {
            assertFalse(UrlSecurityUtils.verify("http://jd.com:8080/x", ALLOW).ok());
            assertFalse(UrlSecurityUtils.verify("http://jd.com:22/x", ALLOW).ok());
        }

        @Test
        @DisplayName("空域名与畸形地址拒绝但不抛异常")
        void malformedRejectedGracefully() {
            assertFalse(UrlSecurityUtils.verify(null, ALLOW).ok());
            assertFalse(UrlSecurityUtils.verify("", ALLOW).ok());
            assertFalse(UrlSecurityUtils.verify("not-a-url", ALLOW).ok());
        }
    }
}
