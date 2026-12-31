package com.sae.agent.tools;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.ObjectMapper;

/**
 * 工具结果大小控制：把结果 JSON 压到预算字符数内（默认 3800），保证拼进 ReAct 观察消息（截断上限 4000 字）后仍是完整合法 JSON，
 * 模型（及 STUB 策略）始终能解析。
 *
 * <p>做法：先按字段截断构造结果；若序列化后仍超预算，按「哪个列表贡献字符最多就丢弃其末尾项」循环收缩
 * （列表顺序：requirementPoints / checklist / commonIssues / responsibilities / uncertainties），直到满足预算。</p>
 */
final class ToolResultBudget {

    /** 观察消息截断上限 4000 字之前的安全预算（留 200 字余量给消息头）。 */
    static final int DEFAULT_BUDGET = 3800;

    private ToolResultBudget() {
    }

    /** 截断字符串（null 保持 null）。 */
    static String clip(String value, int max) {
        if (value == null) {
            return null;
        }
        String stripped = value.strip();
        return stripped.length() <= max ? stripped : stripped.substring(0, max);
    }

    /**
     * 收缩结果中的列表直到序列化长度 ≤ budget。lists 传入结果 Map 里可收缩的列表（按优先级顺序，值为 List&lt;?&gt;）。
     */
    static void fit(Map<String, Object> result, List<List<?>> lists, ObjectMapper objectMapper, int budget) {
        if (lists == null || lists.isEmpty()) {
            return;
        }
        while (measure(result, objectMapper) > budget) {
            List<?> longest = null;
            for (List<?> list : lists) {
                if (list != null && list.size() > 1 && (longest == null || list.size() > longest.size())) {
                    longest = list;
                }
            }
            if (longest == null) {
                break;
            }
            removeLast(longest);
        }
    }

    /** 估算字符长度（序列化失败时返回 0，不阻断工具返回）。 */
    private static int measure(Map<String, Object> result, ObjectMapper objectMapper) {
        try {
            return objectMapper.writeValueAsString(result).length();
        } catch (RuntimeException ex) {
            return 0;
        }
    }

    private static void removeLast(List<?> list) {
        if (list instanceof ArrayList<?> arrayList) {
            arrayList.remove(arrayList.size() - 1);
        } else if (list instanceof List<?> raw) {
            Iterator<?> iterator = raw.iterator();
            Object last = null;
            while (iterator.hasNext()) {
                last = iterator.next();
            }
            if (last != null) {
                iterator.remove();
            }
        }
    }
}
