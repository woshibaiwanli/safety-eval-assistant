package com.sae.kb.infra;

import com.sae.kb.domain.ChunkDraft;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * kb_chunk 表的数据访问（派生数据：重建时按 standard_version_id 物理删除旧行再插入）。
 *
 * <p>effect_status 为检索过滤冗余列：随发布写 EFFECTIVE，随版本被替代/废止同步为 SUPERSEDED/REPEALED。</p>
 */
@Repository
public class KbChunkRepository {

    private final JdbcClient jdbc;
    private final KbJson kbJson;

    public KbChunkRepository(JdbcClient jdbc, KbJson kbJson) {
        this.jdbc = jdbc;
        this.kbJson = kbJson;
    }

    /** 物理删除某版本全部切片（重建/重新发布前清理；kb_chunk 无软删语义）。 */
    public int deleteByVersion(long versionId) {
        return jdbc.sql("DELETE FROM kb_chunk WHERE standard_version_id = :versionId")
                .param("versionId", versionId)
                .update();
    }

    /** 插入一个切片（chunk_no 由调用方按条款从 1 起编号）。 */
    public void insert(long clauseId, long versionId, int chunkNo, ChunkDraft draft, String clauseNo,
                       String effectStatus, String industryCode, List<String> domainTags) {
        jdbc.sql("""
                        INSERT INTO kb_chunk
                            (clause_id, standard_version_id, chunk_no, content, char_start, char_end, token_count,
                             clause_no, effect_status, industry_code, domain_tags, embedding_text)
                        VALUES (:clauseId, :versionId, :chunkNo, :content, :charStart, :charEnd, :tokenCount,
                                :clauseNo, :effectStatus, :industryCode, CAST(:domainTags AS jsonb), :embeddingText)
                        """)
                .param("clauseId", clauseId)
                .param("versionId", versionId)
                .param("chunkNo", chunkNo)
                .param("content", draft.content())
                .param("charStart", draft.charStart())
                .param("charEnd", draft.charEnd())
                .param("tokenCount", draft.tokenCount())
                .param("clauseNo", clauseNo)
                .param("effectStatus", effectStatus)
                .param("industryCode", industryCode == null ? "" : industryCode)
                .param("domainTags", kbJson.toJsonStringList(domainTags == null ? List.of() : domainTags))
                .param("embeddingText", draft.embeddingText())
                .update();
    }

    /** 同步某版本全部切片的 effect_status（发布/停用联动）。 */
    public int updateEffectStatus(long versionId, String effectStatus) {
        return jdbc.sql("UPDATE kb_chunk SET effect_status = :effectStatus, updated_at = now()"
                        + " WHERE standard_version_id = :versionId AND deleted_at IS NULL")
                .param("effectStatus", effectStatus)
                .param("versionId", versionId)
                .update();
    }

    public long countByVersion(long versionId) {
        Long count = jdbc.sql("SELECT count(*) FROM kb_chunk WHERE standard_version_id = :versionId AND deleted_at IS NULL")
                .param("versionId", versionId)
                .query(Long.class)
                .single();
        return count == null ? 0 : count;
    }
}
