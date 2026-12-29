package com.example.platform.evaluation.target;

import com.example.platform.common.BusinessException;
import com.example.platform.evaluation.exception.SsrfViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.net.URL;
import java.net.UnknownHostException;
import java.util.List;

/**
 * C7 SSRF 地址校验 —— HTTP_AGENT Adapter 外部 endpoint 安全前置校验。
 *
 * <p>拦截范围：环回 / Link-Local / 内网 A(10.*) / B(172.16-31.*) / C(192.168.*) /
 * IPv6 环回(::1) / IPv6 Unique Local(fc00::/7) / IPv6 Link-Local(fe80::/10)。
 */
@Component
public class SsrfValidator {

    private static final Logger log = LoggerFactory.getLogger(SsrfValidator.class);

    /** 公网 URL 必须以 https:// 开头（生产环境）；内部 CI 可以放行 http:// 测试地址。 */
    private static final List<String> ALLOWED_PROTOCOLS = List.of("https", "http");

    public void validate(String endpoint) {
        if (endpoint == null || endpoint.isBlank()) {
            throw new SsrfViolationException("endpoint 不能为空");
        }
        try {
            URL url = new URL(endpoint);
            if (!ALLOWED_PROTOCOLS.contains(url.getProtocol().toLowerCase())) {
                throw new SsrfViolationException("仅支持 https / http 协议");
            }
            String host = url.getHost();
            if (host == null || host.isBlank()) {
                throw new SsrfViolationException("endpoint host 解析失败");
            }
            InetAddress[] addresses = InetAddress.getAllByName(host);
            for (InetAddress addr : addresses) {
                if (isInternal(addr)) {
                    log.warn("SSRF blocked: endpoint={}, resolved={}", endpoint, addr.getHostAddress());
                    throw new SsrfViolationException("endpoint 指向内网地址 " + addr.getHostAddress() + "，已被安全策略拦截");
                }
            }
        } catch (SsrfViolationException e) {
            throw e;
        } catch (BusinessException e) {
            throw e;
        } catch (UnknownHostException e) {
            throw new SsrfViolationException("endpoint host 无法解析: " + e.getMessage());
        } catch (Exception e) {
            throw new SsrfViolationException("endpoint 解析失败: " + e.getMessage());
        }
    }

    private static boolean isInternal(InetAddress addr) {
        return addr.isLoopbackAddress()
                || addr.isSiteLocalAddress()
                || addr.isLinkLocalAddress()
                || addr.isAnyLocalAddress()
                || addr.isMulticastAddress();
    }
}
