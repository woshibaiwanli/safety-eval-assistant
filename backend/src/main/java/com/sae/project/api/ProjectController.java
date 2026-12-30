package com.sae.project.api;

import com.sae.common.api.IfMatch;
import com.sae.common.api.PageResponse;
import com.sae.common.api.ValidationErrors;
import com.sae.common.domain.ApiException;
import com.sae.common.domain.ErrorCode;
import com.sae.project.api.dto.CreateProjectRequest;
import com.sae.project.api.dto.ProjectDto;
import com.sae.project.api.dto.UpdateProjectRequest;
import com.sae.project.app.ProjectAppService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 项目（登录即可访问；管理员与评估员都可维护，需求 4.6）。 */
@RestController
@RequestMapping("/api/projects")
public class ProjectController {

    private final ProjectAppService projectAppService;

    public ProjectController(ProjectAppService projectAppService) {
        this.projectAppService = projectAppService;
    }

    @GetMapping
    public PageResponse<ProjectDto> list(
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer pageSize,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String industry) {
        return projectAppService.list(page, pageSize, keyword, industry);
    }

    @PostMapping
    public ResponseEntity<ProjectDto> create(@Valid @RequestBody CreateProjectRequest request,
                                             BindingResult bindingResult) {
        if (bindingResult.hasErrors()) {
            throw new ApiException(ErrorCode.PROJ_1001, "项目字段校验失败", ValidationErrors.from(bindingResult));
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(projectAppService.create(request));
    }

    @GetMapping("/{id}")
    public ProjectDto get(@PathVariable long id) {
        return projectAppService.get(id);
    }

    @PatchMapping("/{id}")
    public ProjectDto update(@PathVariable long id,
                             @RequestHeader(value = "If-Match", required = false) String ifMatch,
                             @Valid @RequestBody UpdateProjectRequest request,
                             BindingResult bindingResult) {
        if (bindingResult.hasErrors()) {
            throw new ApiException(ErrorCode.PROJ_1001, "项目字段校验失败", ValidationErrors.from(bindingResult));
        }
        return projectAppService.update(id, IfMatch.require(ifMatch), request);
    }
}
