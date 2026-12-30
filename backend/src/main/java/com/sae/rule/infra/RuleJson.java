package com.sae.rule.infra;

import com.sae.rule.domain.StepTier;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.ObjectMapper;

/** scoring_rule.step_tiers（jsonb）的读写：固定输出 [{from,to,points}]，to 可为 null。 */
final class RuleJson {

    private RuleJson() {
    }

    /** null → null；否则输出 JSON 数组文本。 */
    static String toStepTiersJson(ObjectMapper objectMapper, List<StepTier> tiers) {
        if (tiers == null) {
            return null;
        }
        List<Map<String, Object>> array = new ArrayList<>();
        for (StepTier tier : tiers) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("from", tier.from());
            item.put("to", tier.to());
            item.put("points", tier.points());
            array.add(item);
        }
        return objectMapper.writeValueAsString(array);
    }

    /** null/空文本 → null；否则解析为阶梯列表。 */
    static List<StepTier> fromStepTiersJson(ObjectMapper objectMapper, String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        StepTier[] array = objectMapper.readValue(json, StepTier[].class);
        List<StepTier> tiers = new ArrayList<>(array.length);
        for (StepTier tier : array) {
            tiers.add(tier);
        }
        return List.copyOf(tiers);
    }
}
