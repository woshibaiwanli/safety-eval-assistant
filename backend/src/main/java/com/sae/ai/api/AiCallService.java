package com.sae.ai.api;

import com.sae.ai.api.dto.AiCallDetailDto;
import com.sae.ai.api.dto.AiCallDto;
import com.sae.common.api.PageResponse;

/**
 * AI 调用记录查询服务（ai 模块对外查询端口；实现 {@code AiCallQueryAppService} 在 ai.app）。
 *
 * <p>权限口径：ADMIN 可看全部；非 ADMIN 强制只看 {@code actor_id = 当前用户}。越权/不存在统一 404 SAE-AI-4006。</p>
 */
public interface AiCallService {

    /**
     * 分页查询调用记录。
     *
     * @param purpose  AiPurpose 枚举码（可空；非法 → 400 SAE-SYS-1001）
     * @param status   调用状态码（可空；非法 → 400 SAE-SYS-1001）
     * @param page     页码（从 1 起，可空）
     * @param pageSize 每页条数（1–50，可空）
     */
    PageResponse<AiCallDto> list(String purpose, String status, Integer page, Integer pageSize);

    /** 查询单条调用记录详情；非 UUID/不存在/非本人（非 ADMIN）→ 404 SAE-AI-4006。 */
    AiCallDetailDto get(String aiCallId);
}
