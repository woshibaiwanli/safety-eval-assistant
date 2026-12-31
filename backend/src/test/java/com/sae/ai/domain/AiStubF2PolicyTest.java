package com.sae.ai.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.sae.ai.api.F2InterpretCommand;
import com.sae.ai.app.StubF2Policy;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * F2 Stub 策略单测（m4-spec §2）：输出 JSON 可被 Jackson 解析、确定性、quote 均为条款原文子串（去空白）、
 * 无档案 → uncertainties 含“通用版”、有档案 → SITE/PERSON 文本含企业信息、不同档案输出不同、
 * 不含 score/points/level/deduction 数值字段。
 */
class AiStubF2PolicyTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final String CLAUSE_TEXT = "每台风力发电机组的机舱内应配置不少于两具手提式干粉灭火器，并固定在便于取用的位置。"
            + "场站应明确灭火器的检查周期，每次检查应核对压力指示与外观状态。"
            + "发现压力异常、软管老化或超过检定有效期的，应记录并立即更换处置。";

    private static F2InterpretCommand command(String profileSummary) {
        return new F2InterpretCommand("5", "SYN-LXFD-04-001", "风机机舱灭火器配置与检查", "SYN-LXFD-2026",
                "陆上风电评估演示标准（合成）", CLAUSE_TEXT, profileSummary,
                "R-FIRE-001 灭火器未按要求检查或失效（固定分口径）", "");
    }

    private static String normalize(String text) {
        return text == null ? "" : text.replaceAll("\\s+", "").replace("\u3000", "");
    }

    @Test
    void outputIsDeterministicAndParseableJson() {
        String first = StubF2Policy.build(command("企业/场站：示范陆上风电场；行业：陆上风电"));
        String second = StubF2Policy.build(command("企业/场站：示范陆上风电场；行业：陆上风电"));

        assertThat(first).isEqualTo(second);
        JsonNode root = MAPPER.readTree(first);
        assertThat(root.isObject()).isTrue();
        assertThat(root.path("applicableScope").isString()).isTrue();
        assertThat(root.path("applicableScope").asString()).contains("陆上风电评估演示标准").contains("SYN-LXFD-2026");
        assertThat(root.path("requirementPoints").isArray()).isTrue();
        assertThat(root.path("checklist").isArray()).isTrue();
        assertThat(root.path("commonIssues").isArray()).isTrue();
        assertThat(root.path("responsibilities").isArray()).isTrue();
        assertThat(root.path("uncertainties").isArray()).isTrue();
    }

    @Test
    void quotesOfOriginalPointsAreSubstringsOfClauseText() {
        JsonNode root = MAPPER.readTree(StubF2Policy.build(command("")));

        int originalCount = 0;
        for (JsonNode point : root.path("requirementPoints")) {
            String label = point.path("sourceLabel").asString();
            if ("ORIGINAL".equals(label)) {
                originalCount++;
                String quote = point.path("quote").asString();
                assertThat(quote).isNotBlank();
                assertThat(normalize(CLAUSE_TEXT)).contains(normalize(quote));
                assertThat(normalize(quote)).isEqualTo(normalize(point.path("text").asString()
                        .replaceFirst("^要求点\\d+：", "")));
            } else {
                assertThat(label).isEqualTo("INFERENCE");
                assertThat(point.path("quote").isNull() || point.path("quote").asString().isEmpty()).isTrue();
                assertThat(point.path("text").asString()).contains("推演");
            }
        }
        assertThat(originalCount).isGreaterThanOrEqualTo(2);
        // checklist 三类齐全；commonIssues 含 RULE_KB 与 AI_INFERENCE
        List<String> types = new ArrayList<>();
        root.path("checklist").forEach(item -> types.add(item.path("type").asString()));
        assertThat(types).containsExactly("DOCUMENT", "SITE", "PERSON");
        List<String> sources = new ArrayList<>();
        root.path("commonIssues").forEach(item -> sources.add(item.path("source").asString()));
        assertThat(sources).contains("RULE_KB", "AI_INFERENCE");
    }

    @Test
    void withoutProfileGenericVersionIsExplicit() {
        JsonNode root = MAPPER.readTree(StubF2Policy.build(command("")));

        List<String> uncertainties = new ArrayList<>();
        root.path("uncertainties").forEach(node -> uncertainties.add(node.asString()));
        assertThat(uncertainties).anyMatch(text -> text.contains("通用版"));
        assertThat(uncertainties).anyMatch(text -> text.contains("未提供企业档案"));

        // 无档案：责任建议明确“未结合企业档案”，SITE 条目为通用文案（不含企业名）
        root.path("responsibilities").forEach(role -> assertThat(role.path("reason").asString())
                .contains("通用职能建议，未结合企业档案"));
        String allText = root.toString();
        assertThat(allText).doesNotContain("示范陆上风电场");
    }

    @Test
    void withProfileCompanyIndustryEquipmentAppearInSiteOrPerson() {
        String profile = "企业/场站：示范陆上风电场；行业：陆上风电；业态：风力发电；设备：风力发电机组、灭火器；岗位：安全员";
        JsonNode root = MAPPER.readTree(StubF2Policy.build(command(profile)));

        List<String> texts = new ArrayList<>();
        root.path("checklist").forEach(item -> {
            texts.add(item.path("object").asString());
            texts.add(item.path("action").asString());
            texts.add(item.path("judgment").asString());
        });
        String joined = String.join("\n", texts);
        assertThat(joined).contains("示范陆上风电场");
        assertThat(joined).contains("陆上风电");
        assertThat(joined).contains("风力发电机组");
        assertThat(String.join("\n", texts)).contains("对照企业档案核查");

        // uncertainties 引用企业名
        List<String> uncertainties = new ArrayList<>();
        root.path("uncertainties").forEach(node -> uncertainties.add(node.asString()));
        assertThat(uncertainties).anyMatch(text -> text.contains("示范陆上风电场"));
    }

    @Test
    void differentProfilesProduceDifferentOutput() {
        String windProfile = "企业/场站：示范陆上风电场；行业：陆上风电；设备：风力发电机组；岗位：安全员";
        String thermalProfile = "企业/场站：某火电厂；行业：THERMAL_POWER；设备：锅炉、汽轮机；岗位：锅炉专工";

        String windJson = StubF2Policy.build(command(windProfile));
        String thermalJson = StubF2Policy.build(command(thermalProfile));

        assertThat(windJson).isNotEqualTo(thermalJson);
        assertThat(windJson).contains("示范陆上风电场").doesNotContain("某火电厂");
        assertThat(thermalJson).contains("某火电厂").contains("锅炉").doesNotContain("示范陆上风电场");
    }

    @Test
    void noScorePointsLevelDeductionFieldsOrWords() {
        String json = StubF2Policy.build(command("企业/场站：示范陆上风电场；行业：陆上风电"));
        // 不得出现名为 score/points/deduction/level 的字段（requirementPoints 是契约内的结构字段，允许）
        assertThat(json).doesNotContain("\"score\"").doesNotContain("\"points\"")
                .doesNotContain("\"level\"").doesNotContain("\"deduction\"");
        String lower = json.toLowerCase();
        assertThat(lower).doesNotContain("score").doesNotContain("deduction");
    }
}
