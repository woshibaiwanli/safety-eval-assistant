package com.sae.common.infra;

/**
 * 幂等重放结果：首次 reserve 抢占成功时 {@code replayed=false}（body 为 null）；
 * 同 key 同请求体且已完成时 {@code replayed=true}，调用方直接把 {@code statusCode + body} 作为首次响应返回。
 *
 * @param statusCode 首次响应的 HTTP 状态码
 * @param body       首次响应体（JSONB 反序列化出的 JsonNode；可能为 null）
 * @param replayed   是否为重放（true=直接返回首次响应，不再执行业务）
 */
public record Replay(int statusCode, tools.jackson.databind.JsonNode body, boolean replayed) {

    /** 首次抢占成功（无历史可重放）。 */
    public static Replay none() {
        return new Replay(0, null, false);
    }
}
