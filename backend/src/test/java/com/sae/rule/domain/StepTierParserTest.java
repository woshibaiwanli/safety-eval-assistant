package com.sae.rule.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

/** StepTierParser 单测：文本语法（1-2:1;3-:2）与 JSON 数组两种语法及错误消息。 */
class StepTierParserTest {

    private static void assertTier(StepTier tier, int from, Integer to, String points) {
        assertThat(tier.from()).isEqualTo(from);
        assertThat(tier.to()).isEqualTo(to);
        assertThat(tier.points()).isEqualByComparingTo(new BigDecimal(points));
    }

    @Test
    void parsesTextSyntax() {
        List<StepTier> tiers = StepTierParser.parse("1-2:1;3-:2");
        assertThat(tiers).hasSize(2);
        assertTier(tiers.get(0), 1, 2, "1");
        assertTier(tiers.get(1), 3, null, "2");
    }

    @Test
    void textSyntaxAcceptsSpacesPlusSignChinesePunctuationAndDecimals() {
        List<StepTier> tiers = StepTierParser.parseText(" 1 - 2 : 1.5 ; 3+ : 2.25 ");
        assertThat(tiers).hasSize(2);
        assertTier(tiers.get(0), 1, 2, "1.5");
        assertTier(tiers.get(1), 3, null, "2.25");

        tiers = StepTierParser.parseText("1-2：1；3-：2");
        assertThat(tiers).hasSize(2);
        assertTier(tiers.get(1), 3, null, "2");

        // 单值等价于无上限
        tiers = StepTierParser.parseText("3:2");
        assertTier(tiers.get(0), 3, null, "2");

        // 允许尾部分号
        tiers = StepTierParser.parseText("1-2:1;");
        assertThat(tiers).hasSize(1);

        // 三档
        tiers = StepTierParser.parseText("1-1:1;2-3:2;4-:3");
        assertThat(tiers).hasSize(3);
        assertTier(tiers.get(2), 4, null, "3");
    }

    @Test
    void textSyntaxRejectsBadInput() {
        for (String bad : List.of("", "   ", "1-2", "1-2:", ":1", "a-b:1", "1-2:x", "1-2:-1", "1-2:1:2",
                "1--2:1", "1-2+:1", "1-2:1;bad", "1-2:1;;x:y", ";")) {
            assertThatThrownBy(() -> StepTierParser.parseText(bad))
                    .as("输入=%s", bad)
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("阶梯");
        }
    }

    @Test
    void parsesJsonSyntax() {
        List<StepTier> tiers = StepTierParser.parse(
                "[{\"from\":1,\"to\":2,\"points\":2},{\"from\":3,\"to\":null,\"points\":4}]");
        assertThat(tiers).hasSize(2);
        assertTier(tiers.get(0), 1, 2, "2");
        assertTier(tiers.get(1), 3, null, "4");
    }

    @Test
    void jsonSyntaxAcceptsWhitespaceNewlinesAnyKeyOrderAndMissingTo() {
        String json = """
                [
                  { "points": 1.5, "from": 1, "to": 2 },
                  { "from": 3, "points": 2 }
                ]
                """;
        List<StepTier> tiers = StepTierParser.parse(json);
        assertThat(tiers).hasSize(2);
        assertTier(tiers.get(0), 1, 2, "1.5");
        assertTier(tiers.get(1), 3, null, "2");

        // 空数组
        assertThat(StepTierParser.parse("[]")).isEmpty();
        assertThat(StepTierParser.parse(" [ ] ")).isEmpty();

        // 空对象 → 各字段为 null（交给校验器报错）
        List<StepTier> emptyObj = StepTierParser.parse("[{}]");
        assertThat(emptyObj).hasSize(1);
        assertThat(emptyObj.get(0).from()).isNull();
        assertThat(emptyObj.get(0).to()).isNull();
        assertThat(emptyObj.get(0).points()).isNull();
    }

    @Test
    void jsonSyntaxRejectsBadInput() {
        for (String bad : List.of(
                "[",
                "[{",
                "[{\"from\":1,\"to\":2,\"points\":1}",
                "[{\"from\":1,\"to\":2,\"points\":1},]",
                "[{\"from\":1,\"to\":2,\"points\":1}] x",
                "[{\"from\":\"1\",\"to\":2,\"points\":1}]",
                "[{\"from\":1.5,\"to\":2,\"points\":1}]",
                "[{\"from\":1,\"to\":2,\"points\":\"1\"}]",
                "[{\"from\":1,\"to\":2,\"points\":1,\"extra\":3}]",
                "[{\"from\":1 \"to\":2,\"points\":1}]",
                "[{from:1,to:2,points:1}]",
                "[1,2]")) {
            assertThatThrownBy(() -> StepTierParser.parse(bad))
                    .as("输入=%s", bad)
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("阶梯");
        }
    }

    @Test
    void parseDispatchesByLeadingBracket() {
        assertThat(StepTierParser.parse("  [{\"from\":1,\"to\":null,\"points\":1}]  ")).hasSize(1);
        assertThat(StepTierParser.parse("1-2:1")).hasSize(1);
        assertThatThrownBy(() -> StepTierParser.parse(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("阶梯分档不能为空");
        assertThatThrownBy(() -> StepTierParser.parse("  "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("阶梯分档不能为空");
    }
}
