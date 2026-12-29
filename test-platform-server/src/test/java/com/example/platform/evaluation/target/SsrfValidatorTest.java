package com.example.platform.evaluation.target;

import com.example.platform.evaluation.exception.SsrfViolationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** SsrfValidator 单测 —— C7 SSRF 拦截规则全覆盖。 */
class SsrfValidatorTest {

    private SsrfValidator validator;

    @BeforeEach
    void setUp() {
        validator = new SsrfValidator();
    }

    // ========== 环回地址 ==========

    @Test
    void shouldBlockLoopbackV4() {
        assertThatThrownBy(() -> validator.validate("http://127.0.0.1:8080/api"))
                .isInstanceOf(SsrfViolationException.class)
                .hasMessageContaining("内网地址");
    }

    @Test
    void shouldBlockLoopbackHostname() {
        assertThatThrownBy(() -> validator.validate("http://localhost/admin"))
                .isInstanceOf(SsrfViolationException.class)
                .hasMessageContaining("内网地址");
    }

    // ========== 内网 A/B/C 段 ==========

    @Test
    void shouldBlockPrivateA_10dot() {
        assertThatThrownBy(() -> validator.validate("http://10.0.0.1/something"))
                .isInstanceOf(SsrfViolationException.class);
    }

    @Test
    void shouldBlockPrivateB_172dot() {
        assertThatThrownBy(() -> validator.validate("http://172.16.0.1/"))
                .isInstanceOf(SsrfViolationException.class);
        assertThatThrownBy(() -> validator.validate("http://172.31.255.255/"))
                .isInstanceOf(SsrfViolationException.class);
    }

    @Test
    void shouldBlockPrivateC_192dot168() {
        assertThatThrownBy(() -> validator.validate("http://192.168.1.1/"))
                .isInstanceOf(SsrfViolationException.class);
    }

    // ========== 空/非法 ==========

    @Test
    void shouldRejectNull() {
        assertThatThrownBy(() -> validator.validate(null))
                .isInstanceOf(SsrfViolationException.class);
    }

    @Test
    void shouldRejectBlank() {
        assertThatThrownBy(() -> validator.validate("   "))
                .isInstanceOf(SsrfViolationException.class);
    }

    @Test
    void shouldRejectFtpProtocol() {
        assertThatThrownBy(() -> validator.validate("ftp://example.com/file"))
                .isInstanceOf(SsrfViolationException.class)
                .hasMessageContaining("仅支持");
    }

    // ========== 公网放行 ==========

    @Test
    void shouldAllowPublicHttps() {
        assertThatCode(() -> validator.validate("https://api.openai.com/v1/chat/completions"))
                .doesNotThrowAnyException();
    }

    @Test
    void shouldAllowPublicHttp() {
        assertThatCode(() -> validator.validate("http://example.com/public"))
                .doesNotThrowAnyException();
    }
}
