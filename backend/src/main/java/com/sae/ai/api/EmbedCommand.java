package com.sae.ai.api;

import java.util.List;

/**
 * 向量化命令：texts 为待向量化文本（单次 ≤32 条，超出的由调用方分批）；purpose 只能取 EMBED_QUERY / EMBED_DOC。
 * actorId/refType/refId 仅用于 ai_call_log 留痕（可空）。
 */
public record EmbedCommand(List<String> texts, AiPurpose purpose, Long actorId, String refType, String refId) {

    public EmbedCommand {
        if (texts == null) {
            texts = List.of();
        }
        if (purpose != AiPurpose.EMBED_QUERY && purpose != AiPurpose.EMBED_DOC) {
            throw new IllegalArgumentException("EmbedCommand.purpose 只能为 EMBED_QUERY 或 EMBED_DOC");
        }
    }
}
