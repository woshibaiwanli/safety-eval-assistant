package com.sae.auth.api;

import java.util.Locale;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 认证与系统信息（免登录）：前端登录页需要提前知道当前是 STUB 还是 REAL 模式，用于全站横幅与提示。
 *
 * <p>该端点属于规划 3.8.2 的“认证与系统”分组，随 M1 的 auth 模块一起完善（CSRF、限速、会话等）。</p>
 */
@RestController
@RequestMapping("/api/system")
public class SystemController {

    private final String aiMode;

    public SystemController(@Value("${sae.ai.mode:STUB}") String aiMode) {
        this.aiMode = aiMode.trim().toUpperCase(Locale.ROOT);
    }

    @GetMapping("/ai-config")
    public Map<String, String> aiConfig() {
        return Map.of("aiMode", aiMode);
    }
}
