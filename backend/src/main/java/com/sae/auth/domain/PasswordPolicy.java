package com.sae.auth.domain;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 密码策略（纯领域规则，不依赖 Spring）：
 * 长度 12–72 字节（BCrypt 上限 72 字节）、至少 3 类字符（大写/小写/数字/符号）、
 * 不得等于用户名、不得与原密码相同、不在内置弱口令表。
 */
public final class PasswordPolicy {

    public static final int MIN_LENGTH = 12;
    public static final int MAX_BYTES = 72;

    /** 常见弱口令/口令模式（小写比较；12 位以上才有意义，短串天然被长度规则拦截）。 */
    private static final Set<String> WEAK = Set.of(
            "123456789012", "1234567890123", "12345678901234", "111111111111", "000000000000",
            "1111111111111", "123123123123", "qwertyuiop12", "qwertyuiop123", "qwerty123456",
            "password1234", "password12345", "passw0rd1234", "admin1234567", "administrator",
            "abc123456789", "abcd1234efgh", "1q2w3e4r5t6y", "1qaz2wsx3edc", "zaq12wsx3edc",
            "iloveyou1234", "welcome12345", "letmein12345", "changeme1234", "woaini1314520",
            "a12345678901", "aa1234567890", "test12345678", "root12345678", "p@ssw0rd1234");

    private PasswordPolicy() {
    }

    /** 返回违反项的中文原因列表；空列表表示通过。 */
    public static List<String> violations(String rawPassword, String username, String oldPassword) {
        List<String> reasons = new ArrayList<>();
        if (rawPassword == null || rawPassword.isEmpty()) {
            reasons.add("密码不能为空");
            return reasons;
        }
        int length = rawPassword.length();
        if (length < MIN_LENGTH) {
            reasons.add("长度至少 " + MIN_LENGTH + " 个字符");
        }
        if (rawPassword.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            reasons.add("长度不能超过 " + MAX_BYTES + " 字节（BCrypt 限制）");
        }
        if (countClasses(rawPassword) < 3) {
            reasons.add("至少包含大写字母、小写字母、数字、符号中的 3 类");
        }
        if (rawPassword.chars().anyMatch(Character::isWhitespace)) {
            reasons.add("不能包含空白字符");
        }
        if (username != null && !username.isBlank() && rawPassword.equalsIgnoreCase(username)) {
            reasons.add("密码不能与用户名相同");
        }
        if (oldPassword != null && !oldPassword.isEmpty() && rawPassword.equals(oldPassword)) {
            reasons.add("新密码不能与原密码相同");
        }
        if (WEAK.contains(rawPassword.toLowerCase(Locale.ROOT))) {
            reasons.add("密码过于常见，请更换更强的密码");
        }
        return reasons;
    }

    public static boolean isValid(String rawPassword, String username, String oldPassword) {
        return violations(rawPassword, username, oldPassword).isEmpty();
    }

    /** 统计字符类别数：小写、大写、数字、其他（符号）。 */
    public static int countClasses(String rawPassword) {
        boolean lower = false;
        boolean upper = false;
        boolean digit = false;
        boolean other = false;
        for (int i = 0; i < rawPassword.length(); i++) {
            char ch = rawPassword.charAt(i);
            if (ch >= 'a' && ch <= 'z') {
                lower = true;
            } else if (ch >= 'A' && ch <= 'Z') {
                upper = true;
            } else if (ch >= '0' && ch <= '9') {
                digit = true;
            } else {
                other = true;
            }
        }
        return (lower ? 1 : 0) + (upper ? 1 : 0) + (digit ? 1 : 0) + (other ? 1 : 0);
    }
}
