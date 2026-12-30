package com.sae.auth.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class PasswordPolicyTest {

    @Test
    void acceptsStrongPassword() {
        assertThat(PasswordPolicy.isValid("Str0ng#Passw0rd", "admin", null)).isTrue();
    }

    @Test
    void rejectsTooShortOrTooLong() {
        assertThat(PasswordPolicy.violations("Ab1#short", "admin", null)).anyMatch(r -> r.contains("至少 12"));
        String longPassword = "Aa1#" + "x".repeat(70);
        assertThat(PasswordPolicy.violations(longPassword, "admin", null)).anyMatch(r -> r.contains("72 字节"));
    }

    @Test
    void requiresAtLeastThreeCharacterClasses() {
        assertThat(PasswordPolicy.violations("abcdefghijkl", "admin", null))
                .anyMatch(r -> r.contains("3 类"));
        assertThat(PasswordPolicy.violations("abcdefgh1234", "admin", null))
                .anyMatch(r -> r.contains("3 类"));
        // 大写+小写+数字 恰好 3 类 → 其它项通过
        assertThat(PasswordPolicy.isValid("Abcdefgh1234", "admin", null)).isTrue();
    }

    @Test
    void rejectsUsernameAsPasswordAndOldPasswordReuse() {
        assertThat(PasswordPolicy.violations("Admin#Pass2026", "Admin#Pass2026", null))
                .anyMatch(r -> r.contains("用户名"));
        assertThat(PasswordPolicy.violations("Admin#Pass2026", "admin", "Admin#Pass2026"))
                .anyMatch(r -> r.contains("原密码"));
    }

    @Test
    void rejectsWeakPasswordAndWhitespace() {
        assertThat(PasswordPolicy.violations("password1234", "admin", null))
                .anyMatch(r -> r.contains("常见"));
        assertThat(PasswordPolicy.violations("Admin# Pass2026", "admin", null))
                .anyMatch(r -> r.contains("空白"));
    }

    @Test
    void rejectsEmptyAndNull() {
        assertThat(PasswordPolicy.violations("", "admin", null)).containsExactly("密码不能为空");
        assertThat(PasswordPolicy.violations(null, "admin", null)).containsExactly("密码不能为空");
    }
}
