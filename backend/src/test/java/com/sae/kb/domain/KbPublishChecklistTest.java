package com.sae.kb.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

/** PublishChecklist 纯单测：各 blocker / warning 与 passed 判定、返回顺序。 */
class KbPublishChecklistTest {

    private static final DocumentMeta OFFICIAL = new DocumentMeta(SourceType.OFFICIAL, "GB-1");
    private static final DocumentMeta CUSTOM = new DocumentMeta(SourceType.CUSTOM, "SYN-1");
    private static final VersionMeta COMPLETE =
            new VersionMeta("张三", LocalDate.of(2026, 1, 15), LocalDate.of(2026, 2, 1));

    private static ClauseView clause(long id, String no, String text, Mandatory mandatory, List<String> tags,
                                     List<Anchor> anchors) {
        return new ClauseView(id, no, text, mandatory, tags, anchors);
    }

    private static ClauseView goodClause(long id, String no) {
        return clause(id, no, "条款正文", Mandatory.MANDATORY, List.of("消防与应急"),
                List.of(new Anchor(1, 0, 10, no, "1")));
    }

    @Test
    void completeAndCleanVersionPassesWithoutWarnings() {
        CheckResult result = PublishChecklist.evaluate(OFFICIAL, COMPLETE, List.of(goodClause(1, "4.1")));
        assertThat(result.passed()).isTrue();
        assertThat(result.blockers()).isEmpty();
        assertThat(result.warnings()).isEmpty();
    }

    @Test
    void noClausesIsBlocker() {
        CheckResult result = PublishChecklist.evaluate(OFFICIAL, COMPLETE, List.of());
        assertThat(result.passed()).isFalse();
        assertThat(result.blockers()).hasSize(1);
        assertThat(result.blockers().get(0).code()).isEqualTo("NO_CLAUSES");
        assertThat(result.blockers().get(0).clauseId()).isNull();
        assertThat(result.blockers().get(0).message()).isEqualTo("版本下没有条款，请先解析或新增条款");
    }

    @Test
    void blankClauseNoIsReportedPerClause() {
        ClauseView ok = goodClause(1, "4.1");
        ClauseView blank = clause(2, "  ", "正文", Mandatory.MANDATORY, List.of("消防"), List.of());
        CheckResult result = PublishChecklist.evaluate(OFFICIAL, COMPLETE, List.of(ok, blank));
        assertThat(result.passed()).isFalse();
        assertThat(result.blockers()).extracting(CheckItem::code, CheckItem::clauseId)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("BLANK_CLAUSE_NO", 2L));
    }

    @Test
    void duplicateClauseNoIsReportedForEveryDuplicatedClause() {
        ClauseView a = goodClause(1, "4.1");
        ClauseView b = goodClause(2, " 4.1 ");
        ClauseView c = goodClause(3, "4.2");
        CheckResult result = PublishChecklist.evaluate(OFFICIAL, COMPLETE, List.of(a, b, c));
        assertThat(result.passed()).isFalse();
        assertThat(result.blockers()).extracting(CheckItem::code, CheckItem::clauseId)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("DUPLICATE_CLAUSE_NO", 1L),
                        org.assertj.core.groups.Tuple.tuple("DUPLICATE_CLAUSE_NO", 2L));
    }

    @Test
    void emptyContentIsReportedPerClause() {
        ClauseView ok = goodClause(1, "4.1");
        ClauseView empty = clause(2, "4.2", "   \n ", Mandatory.MANDATORY, List.of("消防"), List.of());
        CheckResult result = PublishChecklist.evaluate(OFFICIAL, COMPLETE, List.of(ok, empty));
        assertThat(result.passed()).isFalse();
        assertThat(result.blockers()).extracting(CheckItem::code, CheckItem::clauseId)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("EMPTY_CONTENT", 2L));
    }

    @Test
    void missingDomainTagsIsReportedWithClauseNoInMessage() {
        ClauseView ok = goodClause(1, "4.1");
        ClauseView noTags = clause(2, "4.2", "正文", Mandatory.MANDATORY, List.of(), List.of());
        CheckResult result = PublishChecklist.evaluate(OFFICIAL, COMPLETE, List.of(ok, noTags));
        assertThat(result.passed()).isFalse();
        assertThat(result.blockers()).hasSize(1);
        CheckItem item = result.blockers().get(0);
        assertThat(item.code()).isEqualTo("MISSING_DOMAIN_TAGS");
        assertThat(item.clauseId()).isEqualTo(2L);
        assertThat(item.message()).isEqualTo("第 4.2 条缺少领域标签");
    }

    @Test
    void missingReviewerAndEffectiveDateAreBlockersWithoutClauseId() {
        ClauseView ok = goodClause(1, "4.1");
        VersionMeta noReviewer = new VersionMeta("  ", null, LocalDate.of(2026, 2, 1));
        CheckResult r1 = PublishChecklist.evaluate(OFFICIAL, noReviewer, List.of(ok));
        assertThat(r1.passed()).isFalse();
        assertThat(r1.blockers()).extracting(CheckItem::code, CheckItem::clauseId, CheckItem::message)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("MISSING_REVIEWER", null,
                        "未填写核对人/核对日期，请在版本信息中补充"));

        VersionMeta noEffective = new VersionMeta("张三", LocalDate.of(2026, 1, 15), null);
        CheckResult r2 = PublishChecklist.evaluate(OFFICIAL, noEffective, List.of(ok));
        assertThat(r2.passed()).isFalse();
        assertThat(r2.blockers()).extracting(CheckItem::code, CheckItem::message)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("MISSING_EFFECTIVE_DATE", "未填写实施日期"));
    }

    @Test
    void blockersFollowFixedOrder() {
        ClauseView bad = clause(9, "", "  ", Mandatory.UNSPECIFIED, List.of(), List.of());
        VersionMeta incomplete = new VersionMeta("", null, null);
        CheckResult result = PublishChecklist.evaluate(CUSTOM, incomplete, List.of(bad));
        assertThat(result.passed()).isFalse();
        assertThat(result.blockers()).extracting(CheckItem::code).containsExactly(
                "BLANK_CLAUSE_NO", "EMPTY_CONTENT", "MISSING_DOMAIN_TAGS", "MISSING_REVIEWER",
                "MISSING_EFFECTIVE_DATE");
    }

    @Test
    void warningsDoNotBlockAndAreAggregated() {
        ClauseView a = clause(1, "4.1", "正文一", Mandatory.UNSPECIFIED, List.of("消防"), List.of());
        ClauseView b = clause(2, "4.2", "正文二", Mandatory.MANDATORY, List.of("消防"), List.of());
        CheckResult result = PublishChecklist.evaluate(CUSTOM, COMPLETE, List.of(a, b));
        assertThat(result.passed()).isTrue();
        assertThat(result.blockers()).isEmpty();
        assertThat(result.warnings()).extracting(CheckItem::code, CheckItem::message).containsExactly(
                org.assertj.core.groups.Tuple.tuple("CUSTOM_UNVERIFIED", "自定义标准，未经官方核验，发布后仅作演示/内部参考"),
                org.assertj.core.groups.Tuple.tuple("NO_ANCHORS", "2 条条款没有原文锚点"),
                org.assertj.core.groups.Tuple.tuple("UNSPECIFIED_MANDATORY", "1 条条款未标注强制/推荐属性"));
    }

    @Test
    void officialSourceHasNoCustomUnverifiedWarning() {
        ClauseView a = clause(1, "4.1", "正文", Mandatory.RECOMMENDED, List.of("消防"),
                List.of(new Anchor(1, 0, 2, "4.1", null)));
        CheckResult result = PublishChecklist.evaluate(OFFICIAL, COMPLETE, List.of(a));
        assertThat(result.passed()).isTrue();
        assertThat(result.warnings()).isEmpty();
    }
}
