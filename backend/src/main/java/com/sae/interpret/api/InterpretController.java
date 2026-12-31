package com.sae.interpret.api;

import com.sae.interpret.api.dto.InterpretRequest;
import com.sae.interpret.api.dto.InterpretResponse;
import com.sae.interpret.app.InterpretAppService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * F2 条款解读接口（m4-spec §4/§5）：
 *
 * <ul>
 *   <li>POST /api/ai/clause-interpret（登录即可；URL 前缀按规划放在 /api/ai/ 下，但代码属 interpret 模块）→ 200 InterpretResponse；</li>
 * </ul>
 *
 * <p>权限：登录即可（未登录 401 SAE-AUTH-3001）。入参校验在应用层完成（SAE-INT-1001 + fieldErrors），
 * 控制器不做业务判断。</p>
 *
 * <p>M9：原解读笔记接口（POST/GET /api/interpret/notes、GET /api/interpret/notes/{noteId}）随条款解读页下线，
 * 条款解读能力由智能助手（Agent 的 clause_interpret 工具）承接；interpret_note 表与历史数据保留。</p>
 */
@RestController
public class InterpretController {

    private final InterpretAppService interpretAppService;

    public InterpretController(InterpretAppService interpretAppService) {
        this.interpretAppService = interpretAppService;
    }

    /** 条款解读（登录即可）：生成结构化解读草稿；AI 失败时仍 200 + aiStatus=NOT_GENERATED + degradeReason。 */
    @PostMapping("/api/ai/clause-interpret")
    public InterpretResponse interpret(@RequestBody(required = false) InterpretRequest request) {
        return interpretAppService.interpret(request);
    }
}
