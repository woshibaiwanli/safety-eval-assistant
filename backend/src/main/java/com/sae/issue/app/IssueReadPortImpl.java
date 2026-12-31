package com.sae.issue.app;

import com.sae.issue.api.IssueReadPort;
import com.sae.issue.domain.SlotKeys;
import com.sae.issue.domain.SlotValue;
import com.sae.issue.infra.IssueRepository;
import com.sae.issue.infra.IssueRepository.IssueRow;
import com.sae.kb.api.KbRetrievalPort;
import com.sae.rule.api.RuleQueryPort;
import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * {@link IssueReadPort} 实现：从 issue 行 + kb/rule 端口组装 {@link IssueFacts}（供 remediation 生成整改方案）。
 * 全部只读；"宁缺勿编"——槽值缺失返回 null，由调用方按占位处理。
 */
@Service
public class IssueReadPortImpl implements IssueReadPort {

    private final IssueRepository issues;
    private final KbRetrievalPort kbPort;
    private final RuleQueryPort rulePort;
    private final ObjectMapper objectMapper;

    public IssueReadPortImpl(IssueRepository issues, KbRetrievalPort kbPort, RuleQueryPort rulePort,
                             ObjectMapper objectMapper) {
        this.issues = issues;
        this.kbPort = kbPort;
        this.rulePort = rulePort;
        this.objectMapper = objectMapper;
    }

    @Override
    @Transactional(readOnly = true)
    public IssueFacts issueFacts(long issueId) {
        Optional<IssueRow> found = issues.findById(issueId);
        if (found.isEmpty()) {
            return null;
        }
        IssueRow row = found.get();
        Map<String, SlotValue> slots = parseSlots(row.slotsJson());
        String objectName = slotText(slots, "object");
        String location = slotText(slots, "location");
        SlotValue quantity = slots.get("quantity");
        String quantityText = null;
        if (quantity != null && quantity.present()) {
            String unit = quantity.unit() == null ? "" : NormalizedUnit.charOf(quantity.unit());
            quantityText = quantity.value().strip() + (unit.isEmpty() ? "" : " " + unit);
        }

        Long clauseId = row.clauseId();
        String clauseNo = null;
        String clauseTitle = null;
        String clauseExcerpt = null;
        if (clauseId != null) {
            var clause = kbPort.clauseForInterpret(clauseId);
            if (clause != null) {
                clauseNo = clause.clauseNo();
                clauseTitle = clause.clauseTitle();
                clauseExcerpt = excerpt(clause.textContent());
            }
        }
        String ruleCode = row.ruleCode();
        String ruleLevel = null;
        String ruleSummary = null;
        if (row.ruleId() != null) {
            RuleQueryPort.RuleDetail detail = rulePort.findPublishedCurrentById(row.ruleId()).orElse(null);
            if (detail != null) {
                ruleCode = detail.ruleCode();
                ruleLevel = detail.level();
                ruleSummary = summaryOf(detail);
            }
        }
        return new IssueFacts(row.id(), row.projectId(), row.state(), row.evidenceStatus(), row.normalizedText(),
                clauseId, clauseNo, clauseTitle, clauseExcerpt, ruleCode, ruleLevel, ruleSummary,
                row.points(), row.pointsState(), slotText(slots, "defect"), location, objectName,
                quantityText, row.createdBy(), row.version());
    }

    // ------------------------------------------------------------------ 内部

    private Map<String, SlotValue> parseSlots(String json) {
        java.util.Map<String, SlotValue> slots = new java.util.LinkedHashMap<>();
        JsonNode node = readJson(json);
        if (node != null && node.isObject()) {
            for (String key : SlotKeys.ORDER) {
                JsonNode slotNode = node.path(key);
                if (slotNode.isObject()) {
                    slots.put(key, new SlotValue(
                            slotNode.path("value").isString() ? slotNode.path("value").asString() : null,
                            slotNode.path("unit").isString() ? slotNode.path("unit").asString() : null,
                            slotNode.path("source").isString() ? slotNode.path("source").asString() : null,
                            slotNode.path("explicit").asBoolean(false)));
                }
            }
        }
        return slots;
    }

    private static String slotText(Map<String, SlotValue> slots, String key) {
        SlotValue value = slots.get(key);
        return value != null && value.present() ? value.value().strip() : null;
    }

    private static String excerpt(String textContent) {
        if (textContent == null || textContent.isBlank()) {
            return null;
        }
        String text = textContent.strip();
        return text.length() <= 600 ? text : text.substring(0, 600);
    }

    /** 规则计分口径摘要（中文，供整改方案引用；与规则摘要口径一致）。 */
    private static String summaryOf(RuleQueryPort.RuleDetail detail) {
        StringBuilder sb = new StringBuilder();
        switch (detail.calcMode() == null ? "" : detail.calcMode()) {
            case "FIXED" -> sb.append("固定分 ").append(plain(detail.unitPoints())).append(" 分/")
                    .append(NormalizedUnit.charOf(detail.scoringUnit()));
            case "RANGE" -> sb.append("每").append(NormalizedUnit.charOf(detail.scoringUnit()))
                    .append("计 ").append(plain(detail.rangeMin())).append("–")
                    .append(plain(detail.rangeMax())).append(" 分");
            case "STEP" -> sb.append("阶梯计分（按档计分，单条上限")
                    .append(detail.maxPoints() == null ? "—" : plain(detail.maxPoints())).append(" 分）");
            default -> sb.append("计分口径详见规则");
        }
        if (detail.maxPoints() != null && !"STEP".equals(detail.calcMode())) {
            sb.append("，单条上限 ").append(plain(detail.maxPoints())).append(" 分");
        }
        return sb.toString();
    }

    private static String plain(BigDecimal value) {
        return value == null ? "—" : value.stripTrailingZeros().toPlainString();
    }

    private JsonNode readJson(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readTree(raw);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    /** 数量单位展示字（与 NormalizedComposer 展示口径一致；本地副本避免 app→domain 之外依赖）。 */
    private static final class NormalizedUnit {

        private static String charOf(String unit) {
            if (unit == null || unit.isBlank()) {
                return "";
            }
            return switch (unit) {
                case "PER_ITEM" -> "具";
                case "PER_PLACE" -> "处";
                case "PER_POINT" -> "项";
                case "PER_TIME" -> "次";
                case "PER_PERSON" -> "人";
                default -> unit.strip();
            };
        }
    }
}
