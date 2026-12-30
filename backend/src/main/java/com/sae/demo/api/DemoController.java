package com.sae.demo.api;

import com.sae.demo.app.DemoDataService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 合成演示数据一键导入接口（仅 ADMIN）。
 *
 * <p>带“（合成）”后缀的标准、规则、企业档案与项目都是自拟演示数据，用于让空库在几秒内具备可检索、
 * 可计分、可展示的完整样例；生产环境可通过 {@code sae.demo.enabled=false} 关闭。</p>
 *
 * <p>权限：类级 {@code @PreAuthorize("hasRole('ADMIN')")}，评估员调用由 AccessDeniedHandler 统一回
 * 403 SAE-AUTH-3003，未登录回 401 SAE-AUTH-3001；写请求的 CSRF 由全局安全链校验，业务代码不重复处理。</p>
 */
@RestController
@RequestMapping("/api/admin/demo")
@PreAuthorize("hasRole('ADMIN')")
public class DemoController {

    private final DemoDataService demoDataService;

    public DemoController(DemoDataService demoDataService) {
        this.demoDataService = demoDataService;
    }

    /**
     * 幂等导入合成演示数据：重复调用不会产生重复行（脚本开头按演示自然键硬删旧数据后重建）。
     *
     * @return 200 及导入后的各表计数
     */
    @PostMapping("/import")
    public DemoImportResult importDemo() {
        return demoDataService.importDemo();
    }
}
