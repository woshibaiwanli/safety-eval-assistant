package com.sae.rule.domain;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * 阶梯分档解析（纯 Java，不依赖 Jackson；domain 层只允许 JDK 类型）。
 *
 * <p>支持两种语法：</p>
 * <ul>
 *   <li>文本语法：{@code 1-2:1;3-:2}（{@code 3-} 或 {@code 3+} 表示无上限；单值 {@code 3:2} 等价于 {@code 3-:2}；分号可用中文；）</li>
 *   <li>JSON 数组：{@code [{"from":1,"to":2,"points":1},{"from":3,"to":null,"points":2}]}
 *       （允许空白与换行；键顺序任意；未知键报错；缺省 from/points 置 null 由校验器报错）</li>
 * </ul>
 *
 * <p>解析器只负责“语法/类型”，区间是否重叠、from≥1、档数上限等由 {@link RuleValidator} 负责。
 * 语法错误统一抛 {@link IllegalArgumentException}（中文消息）。</p>
 */
public final class StepTierParser {

    private StepTierParser() {
    }

    /** 统一入口：以 {@code [} 开头按 JSON 数组解析，否则按文本语法解析。 */
    public static List<StepTier> parse(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            throw new IllegalArgumentException("阶梯分档不能为空");
        }
        String text = raw.trim();
        if (text.startsWith("[")) {
            return parseJson(text);
        }
        return parseText(text);
    }

    /** 文本语法：{@code 1-2:1;3-:2}。 */
    public static List<StepTier> parseText(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            throw new IllegalArgumentException("阶梯分档不能为空");
        }
        List<StepTier> tiers = new ArrayList<>();
        for (String part : raw.split("[;；]", -1)) {
            String seg = part.trim();
            if (seg.isEmpty()) {
                continue;
            }
            tiers.add(parseSegment(seg));
        }
        if (tiers.isEmpty()) {
            throw new IllegalArgumentException("阶梯分档不能为空");
        }
        return List.copyOf(tiers);
    }

    private static StepTier parseSegment(String seg) {
        String s = seg.replace('：', ':');
        int idx = s.indexOf(':');
        if (idx <= 0 || idx != s.lastIndexOf(':')) {
            throw new IllegalArgumentException("阶梯格式应为 起始-结束:分值（如 1-2:1;3-:2），无法解析：" + seg);
        }
        String left = s.substring(0, idx).replace('–', '-').replace('—', '-')
                .replace('~', '-').replace('～', '-').replaceAll("\\s+", "");
        String right = s.substring(idx + 1).trim();
        if (left.isEmpty()) {
            throw new IllegalArgumentException("阶梯起始值不能为空：" + seg);
        }
        boolean openEnded = false;
        if (left.endsWith("+")) {
            openEnded = true;
            left = left.substring(0, left.length() - 1);
        }
        int dash = left.indexOf('-');
        String fromPart;
        String toPart;
        if (dash < 0) {
            fromPart = left;
            toPart = null;
        } else {
            if (dash != left.lastIndexOf('-')) {
                throw new IllegalArgumentException("阶梯区间格式不正确：" + seg);
            }
            fromPart = left.substring(0, dash);
            toPart = left.substring(dash + 1);
        }
        if (!fromPart.matches("\\d{1,9}")) {
            throw new IllegalArgumentException("阶梯起始值必须是非负整数：" + seg);
        }
        Integer from = Integer.valueOf(fromPart);
        Integer to;
        if (toPart == null || toPart.isEmpty()) {
            to = null;
        } else {
            if (openEnded) {
                throw new IllegalArgumentException("阶梯已用 + 表示无上限，不能再填写结束值：" + seg);
            }
            if (!toPart.matches("\\d{1,9}")) {
                throw new IllegalArgumentException("阶梯结束值必须是非负整数：" + seg);
            }
            to = Integer.valueOf(toPart);
        }
        if (!right.matches("\\d{1,7}(\\.\\d{1,4})?")) {
            throw new IllegalArgumentException("阶梯分值必须是非负数字：" + seg);
        }
        return new StepTier(from, to, new BigDecimal(right));
    }

    // ---------------- 极简 JSON 数组解析（只支持阶梯需要的结构） ----------------

    private static List<StepTier> parseJson(String text) {
        Cursor c = new Cursor(text);
        c.skipWs();
        c.expect('[');
        List<StepTier> tiers = new ArrayList<>();
        c.skipWs();
        if (c.peek() == ']') {
            c.next();
            c.skipWs();
            if (!c.eof()) {
                throw new IllegalArgumentException("阶梯 JSON 结尾存在多余字符");
            }
            return List.of();
        }
        while (true) {
            tiers.add(parseTierObject(c));
            c.skipWs();
            char ch = c.next("阶梯 JSON 数组格式不正确");
            if (ch == ']') {
                break;
            }
            if (ch != ',') {
                throw new IllegalArgumentException("阶梯 JSON 数组格式不正确（缺少逗号或 ]）");
            }
        }
        c.skipWs();
        if (!c.eof()) {
            throw new IllegalArgumentException("阶梯 JSON 结尾存在多余字符");
        }
        return List.copyOf(tiers);
    }

    private static StepTier parseTierObject(Cursor c) {
        c.skipWs();
        c.expect('{');
        Integer from = null;
        Integer to = null;
        BigDecimal points = null;
        c.skipWs();
        if (c.peek() == '}') {
            c.next();
            return new StepTier(null, null, null);
        }
        while (true) {
            c.skipWs();
            String key = c.readString();
            c.skipWs();
            c.expect(':');
            c.skipWs();
            switch (key) {
                case "from" -> from = c.readIntegerOrNull("from");
                case "to" -> to = c.readIntegerOrNull("to");
                case "points" -> points = c.readDecimalOrNull("points");
                default -> throw new IllegalArgumentException("阶梯 JSON 存在不支持的字段：" + key);
            }
            c.skipWs();
            char ch = c.next("阶梯 JSON 对象格式不正确");
            if (ch == '}') {
                break;
            }
            if (ch != ',') {
                throw new IllegalArgumentException("阶梯 JSON 对象格式不正确（缺少逗号或 }）");
            }
        }
        return new StepTier(from, to, points);
    }

    private static final class Cursor {
        private final String s;
        private int pos;

        Cursor(String s) {
            this.s = s;
        }

        boolean eof() {
            return pos >= s.length();
        }

        char peek() {
            if (eof()) {
                throw new IllegalArgumentException("阶梯 JSON 意外结束");
            }
            return s.charAt(pos);
        }

        char next() {
            char ch = peek();
            pos++;
            return ch;
        }

        char next(String message) {
            if (eof()) {
                throw new IllegalArgumentException(message);
            }
            return next();
        }

        void expect(char expected) {
            char ch = next("阶梯 JSON 格式不正确（缺少 " + expected + "）");
            if (ch != expected) {
                throw new IllegalArgumentException("阶梯 JSON 格式不正确（应为 " + expected + "，实际为 " + ch + "）");
            }
        }

        void skipWs() {
            while (pos < s.length() && Character.isWhitespace(s.charAt(pos))) {
                pos++;
            }
        }

        String readString() {
            if (peek() != '"') {
                throw new IllegalArgumentException("阶梯 JSON 的键必须是字符串");
            }
            pos++;
            StringBuilder sb = new StringBuilder();
            while (true) {
                char ch = next("阶梯 JSON 字符串未闭合");
                if (ch == '"') {
                    break;
                }
                if (ch == '\\') {
                    char esc = next("阶梯 JSON 转义不完整");
                    switch (esc) {
                        case '"' -> sb.append('"');
                        case '\\' -> sb.append('\\');
                        case '/' -> sb.append('/');
                        case 'n' -> sb.append('\n');
                        case 't' -> sb.append('\t');
                        case 'r' -> sb.append('\r');
                        case 'b' -> sb.append('\b');
                        case 'f' -> sb.append('\f');
                        case 'u' -> {
                            if (pos + 4 > s.length()) {
                                throw new IllegalArgumentException("阶梯 JSON 的 \\u 转义不完整");
                            }
                            String hex = s.substring(pos, pos + 4);
                            pos += 4;
                            try {
                                sb.append((char) Integer.parseInt(hex, 16));
                            } catch (NumberFormatException ex) {
                                throw new IllegalArgumentException("阶梯 JSON 的 \\u 转义不合法：" + hex);
                            }
                        }
                        default -> throw new IllegalArgumentException("阶梯 JSON 存在不支持的转义：\\" + esc);
                    }
                } else {
                    sb.append(ch);
                }
            }
            return sb.toString();
        }

        private String readToken() {
            int start = pos;
            while (pos < s.length()) {
                char ch = s.charAt(pos);
                if (Character.isWhitespace(ch) || ch == ',' || ch == '}' || ch == ']') {
                    break;
                }
                pos++;
            }
            return s.substring(start, pos);
        }

        Integer readIntegerOrNull(String field) {
            String token = readToken();
            if (token.isEmpty()) {
                throw new IllegalArgumentException("阶梯 JSON 的 " + field + " 缺少值");
            }
            if ("null".equals(token)) {
                return null;
            }
            if (!token.matches("-?\\d{1,9}")) {
                throw new IllegalArgumentException("阶梯 JSON 的 " + field + " 必须是整数或 null，实际为：" + token);
            }
            return Integer.valueOf(token);
        }

        BigDecimal readDecimalOrNull(String field) {
            String token = readToken();
            if (token.isEmpty()) {
                throw new IllegalArgumentException("阶梯 JSON 的 " + field + " 缺少值");
            }
            if ("null".equals(token)) {
                return null;
            }
            if (!token.matches("-?\\d{1,9}(\\.\\d{1,6})?")) {
                throw new IllegalArgumentException("阶梯 JSON 的 " + field + " 必须是数字或 null，实际为：" + token);
            }
            return new BigDecimal(token);
        }
    }
}
