package com.sae.ai.api;

import com.sae.ai.api.dto.AiCallDetailDto;
import com.sae.ai.api.dto.AiCallDto;
import com.sae.common.api.PageResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * AI 调用记录查询（登录即可访问；不提供修改/删除入口）。
 *
 * <p>ADMIN 可看全部；非 ADMIN 只能看到/查到自己的记录（服务层强制按 actor_id 过滤，越权/不存在统一 404 SAE-AI-4006）。
 * purpose / status 非法枚举 → 400 SAE-SYS-1001（fieldErrors）；分页越界 → 400 SAE-SYS-1001，类型不匹配 → 400 SAE-SYS-1002。</p>
 */
@RestController
@RequestMapping("/api/ai/calls")
public class AiCallController {

    private final AiCallService aiCallService;

    public AiCallController(AiCallService aiCallService) {
        this.aiCallService = aiCallService;
    }

    @GetMapping
    public PageResponse<AiCallDto> list(
            @RequestParam(required = false) String purpose,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer pageSize) {
        return aiCallService.list(purpose, status, page, pageSize);
    }

    @GetMapping("/{aiCallId}")
    public AiCallDetailDto get(@PathVariable String aiCallId) {
        return aiCallService.get(aiCallId);
    }
}
