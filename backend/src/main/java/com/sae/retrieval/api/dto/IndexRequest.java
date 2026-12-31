package com.sae.retrieval.api.dto;

/**
 * 索引任务请求（POST /api/retrieval/index，仅 ADMIN）：{@code {versionId?}} 或 {@code {all?}} 或 {@code {}}。
 *
 * <p>versionId 非空 → 只索引该版本（必须是已发布且现行的版本）；否则（all=true 或缺省）→ 索引全部现行版本。
 * versionId 用 String 接收（数字会被 Jackson 转为字符串）；非法数字在服务层报 SAE-RET-1001。</p>
 */
public record IndexRequest(String versionId, Boolean all) {
}
