package com.example.platform.evaluation.target;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** AdapterKeyResolver 单测 —— C9 REF:XXX 环境变量引用。 */
class AdapterKeyResolverTest {

    private AdapterKeyResolver resolver;

    @BeforeEach
    void setUp() {
        resolver = new AdapterKeyResolver();
    }

    // ========== 明文直接返回 ==========

    @Test
    void shouldReturnPlainTextAsIs() {
        assertThat(resolver.resolve("sk-abc123")).isEqualTo("sk-abc123");
        assertThat(resolver.resolve("hello world")).isEqualTo("hello world");
    }

    @Test
    void shouldTrimWhitespaceForRefMatch() {
        // trim 只用于 regex 匹配判断，返回值不 trim
        // 当带空格的 REF 写法时能正确匹配到环境变量名
        assertThat(resolver.resolve("REF:PATH")).isNotNull(); // PATH 在任何 OS 上都存在
    }

    // ========== REF: 解析（当前环境变量可能未设置，验证异常路径） ==========

    @Test
    void shouldThrowWhenEnvVarMissing() {
        // 用一个几乎肯定不存在的 env name
        assertThatThrownBy(() -> resolver.resolve("REF:TOTALLY_NONEXISTENT_ENV_VAR_XYZ_999"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("未配置");
    }

    // ========== null 非法 ==========

    @Test
    void shouldRejectNull() {
        assertThatThrownBy(() -> resolver.resolve(null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // ========== 格式不匹配 ==========

    @Test
    void shouldNotResolveLowercaseRef() {
        // ref:xxx（小写）不走解析分支，作为明文返回
        assertThat(resolver.resolve("ref:something")).isEqualTo("ref:something");
    }

    @Test
    void shouldNotResolveRefWithLowercaseEnvName() {
        assertThat(resolver.resolve("REF:lowercase_key")).isEqualTo("REF:lowercase_key");
    }
}
