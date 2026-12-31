package com.sae.agent.api.dto;

import java.util.List;

/** GET /api/agent/sessions/{id} 响应体：{session, messages(全量 asc), runs(最近 10 条 id 倒序)}。 */
public record SessionDetailDto(SessionDto session, List<MessageDto> messages, List<RunBriefDto> runs) {

    public SessionDetailDto {
        messages = messages == null ? List.of() : List.copyOf(messages);
        runs = runs == null ? List.of() : List.copyOf(runs);
    }
}
