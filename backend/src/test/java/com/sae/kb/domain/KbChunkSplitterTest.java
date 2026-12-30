package com.sae.kb.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** ChunkSplitter 纯单测：≤300 单块、>300 分段打包、硬上限 600、偏移精确、零散段并入、embeddingText 格式。 */
class KbChunkSplitterTest {

    private static List<ChunkDraft> split(String text) {
        return ChunkSplitter.split("SYN-1", "V1.0", "4.1", "消防要求", text, "WIND_POWER",
                List.of("消防与应急", "设备设施"));
    }

    /** 校验每个 chunk 的 content/偏移精确等于原文子串，且 chunkNo 从 1 连续、不超过硬上限。 */
    private static void assertExactOffsets(String text, List<ChunkDraft> chunks) {
        int expectedNo = 1;
        for (ChunkDraft chunk : chunks) {
            assertThat(chunk.chunkNo()).isEqualTo(expectedNo++);
            assertThat(chunk.content()).isEqualTo(text.substring(chunk.charStart(), chunk.charEnd()));
            assertThat(chunk.charEnd()).isGreaterThan(chunk.charStart());
            assertThat(chunk.content()).isNotBlank();
            assertThat(chunk.tokenCount()).isEqualTo(chunk.content().length());
            assertThat(chunk.content().length()).isLessThanOrEqualTo(ChunkSplitter.HARD_MAX);
            assertThat(chunk.embeddingText()).endsWith("\n" + chunk.content());
        }
    }

    @Test
    void shortClauseBecomesSingleChunkWithWholeOffsets() {
        String text = "应按规定配置灭火器，并定期检查。";
        List<ChunkDraft> chunks = split(text);
        assertThat(chunks).hasSize(1);
        ChunkDraft chunk = chunks.get(0);
        assertThat(chunk.chunkNo()).isEqualTo(1);
        assertThat(chunk.charStart()).isZero();
        assertThat(chunk.charEnd()).isEqualTo(text.length());
        assertThat(chunk.content()).isEqualTo(text);
        assertThat(chunk.tokenCount()).isEqualTo(text.length());
        assertExactOffsets(text, chunks);
    }

    @Test
    void exactly300CharsIsStillSingleChunk() {
        String text = "甲".repeat(300);
        List<ChunkDraft> chunks = split(text);
        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0).content()).hasSize(300);
    }

    @Test
    void blankTextReturnsEmptyList() {
        assertThat(split(null)).isEmpty();
        assertThat(split("")).isEmpty();
        assertThat(split("   \n \n\t ")).isEmpty();
    }

    @Test
    void longClauseIsPackedIntoChunksAroundTargetRange() {
        // 5 段各 100 字，段间换行；总长 504 > 300，应分多块且各块 ≤ 600
        String para = "甲".repeat(99) + "。";
        String text = String.join("\n", para, para, para, para, para);
        List<ChunkDraft> chunks = split(text);

        assertThat(chunks.size()).isGreaterThanOrEqualTo(2);
        assertExactOffsets(text, chunks);
        // 首块达到目标区间（≥200 且 ≤400）
        assertThat(chunks.get(0).content().length()).isBetween(ChunkSplitter.TARGET_MIN, 400);
        // 所有块合起来覆盖：非空白字符不丢
        String joined = String.join("", chunks.stream().map(ChunkDraft::content).toList());
        assertThat(joined.replace("\n", "")).isEqualTo(text.replace("\n", ""));
        // 范围按原文顺序递增
        for (int i = 1; i < chunks.size(); i++) {
            assertThat(chunks.get(i).charStart()).isGreaterThan(chunks.get(i - 1).charStart());
        }
    }

    @Test
    void singleParagraphOver600IsHardSplitPreferringSentenceEnd() {
        // 前 580 字 + 句号 + 700 字：第一刀应落在 560–600 内的句号之后（581），而不是硬切 600
        String text = "甲".repeat(580) + "。" + "乙".repeat(700);
        List<ChunkDraft> chunks = split(text);

        assertThat(chunks.size()).isGreaterThanOrEqualTo(2);
        assertExactOffsets(text, chunks);
        ChunkDraft first = chunks.get(0);
        assertThat(first.content()).hasSize(581);
        assertThat(first.content()).endsWith("。");
        assertThat(first.charStart()).isZero();
        assertThat(chunks.get(1).charStart()).isEqualTo(581);
    }

    @Test
    void singleParagraphWithoutSentenceEndIsCutAtHardMax() {
        String text = "丙".repeat(1300);
        List<ChunkDraft> chunks = split(text);
        assertExactOffsets(text, chunks);
        assertThat(chunks.get(0).charEnd()).isEqualTo(600);
        assertThat(chunks.get(1).charStart()).isEqualTo(600);
        assertThat(chunks).hasSize(3);
        assertThat(chunks.get(2).content()).hasSize(100);
    }

    @Test
    void scatteredShortLineIsMergedIntoAdjacentChunk() {
        String longLine = "甲".repeat(250);
        String shortLine = "短句。";
        String tail = "乙".repeat(100);
        String text = longLine + "\n" + shortLine + "\n" + tail;
        List<ChunkDraft> chunks = split(text);

        assertThat(chunks).hasSize(2);
        assertExactOffsets(text, chunks);
        assertThat(chunks.get(0).content()).contains(shortLine);
        assertThat(chunks.get(0).content()).isEqualTo(text.substring(0, longLine.length() + 1 + shortLine.length()));
        assertThat(chunks.get(1).content()).isEqualTo(tail);
    }

    @Test
    void offsetsAreExactEvenWithLeadingWhitespace() {
        String text = "  " + "丁".repeat(99) + "。" + "\n" + "戊".repeat(120) + "。" + "\n" + "己".repeat(80) + "。";
        List<ChunkDraft> chunks = split(text);
        assertThat(chunks).isNotEmpty();
        assertExactOffsets(text, chunks);
        // 不 trim：首块从 0 开始（保留前导空白）
        assertThat(chunks.get(0).charStart()).isZero();
        assertThat(chunks.get(0).content()).startsWith("  ");
    }

    @Test
    void embeddingTextMatchesContractFormat() {
        String content = "应配置灭火器。";
        List<ChunkDraft> chunks = ChunkSplitter.split("SYN-1", "V1.0", "4.1", "消防要求", content, "WIND_POWER",
                List.of("消防与应急", "设备设施"));
        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0).embeddingText())
                .isEqualTo("SYN-1 4.1 消防要求 [WIND_POWER] 领域:消防与应急/设备设施\n" + content);
    }

    @Test
    void embeddingTextOmitsEmptyTitleIndustryAndTags() {
        List<ChunkDraft> chunks = ChunkSplitter.split("SYN-1", "V1.0", "4.1", "", "正文内容。", "", null);
        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0).embeddingText()).isEqualTo("SYN-1 4.1 领域:\n正文内容。");
    }
}
