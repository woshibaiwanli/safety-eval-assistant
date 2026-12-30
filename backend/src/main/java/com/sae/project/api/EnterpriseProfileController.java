package com.sae.project.api;

import com.sae.common.api.IfMatch;
import com.sae.common.api.ValidationErrors;
import com.sae.common.domain.ApiException;
import com.sae.common.domain.ErrorCode;
import com.sae.project.api.dto.ProfileDto;
import com.sae.project.api.dto.SaveProfileRequest;
import com.sae.project.app.ProjectAppService;
import jakarta.validation.Valid;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 项目下的企业档案（读取需登录；保存需登录 + CSRF + If-Match: &lt;profile.version&gt;）。 */
@RestController
@RequestMapping("/api/projects/{projectId}/enterprise-profile")
public class EnterpriseProfileController {

    private final ProjectAppService projectAppService;

    public EnterpriseProfileController(ProjectAppService projectAppService) {
        this.projectAppService = projectAppService;
    }

    @GetMapping
    public ProfileDto get(@PathVariable long projectId) {
        return projectAppService.getProfile(projectId);
    }

    @PutMapping
    public ProfileDto save(@PathVariable long projectId,
                           @RequestHeader(value = "If-Match", required = false) String ifMatch,
                           @Valid @RequestBody SaveProfileRequest request,
                           BindingResult bindingResult) {
        if (bindingResult.hasErrors()) {
            throw new ApiException(ErrorCode.PROJ_1001, "企业档案字段校验失败", ValidationErrors.from(bindingResult));
        }
        return projectAppService.saveProfile(projectId, IfMatch.require(ifMatch), request);
    }
}
