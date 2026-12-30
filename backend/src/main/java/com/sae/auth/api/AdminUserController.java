package com.sae.auth.api;

import com.sae.auth.api.dto.CreateUserRequest;
import com.sae.auth.api.dto.ResetPasswordRequest;
import com.sae.auth.api.dto.UpdateUserRequest;
import com.sae.auth.api.dto.UserDto;
import com.sae.auth.api.dto.UserListQuery;
import com.sae.auth.domain.Role;
import com.sae.auth.domain.UserStatus;
import com.sae.common.api.PageQuery;
import com.sae.common.api.PageResponse;
import com.sae.common.api.ValidationErrors;
import com.sae.common.domain.ApiException;
import com.sae.common.domain.ErrorCode;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 用户管理（仅 ADMIN）。新建用户必须给临时密码（满足策略）；重置/停用后旧会话立即失效。 */
@RestController
@RequestMapping("/api/admin/users")
@PreAuthorize("hasRole('ADMIN')")
public class AdminUserController {

    private final UserAdminService userAdminService;

    public AdminUserController(UserAdminService userAdminService) {
        this.userAdminService = userAdminService;
    }

    @GetMapping
    public PageResponse<UserDto> list(
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer pageSize,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Role role,
            @RequestParam(required = false) UserStatus status) {
        return userAdminService.list(new UserListQuery(PageQuery.of(page, pageSize), keyword, role, status));
    }

    @PostMapping
    public ResponseEntity<UserDto> create(@Valid @RequestBody CreateUserRequest request, BindingResult bindingResult) {
        if (bindingResult.hasErrors()) {
            throw new ApiException(ErrorCode.AUTH_1001, "用户字段校验失败", ValidationErrors.from(bindingResult));
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(userAdminService.create(request));
    }

    @PatchMapping("/{id}")
    public UserDto update(@PathVariable long id, @RequestBody UpdateUserRequest request) {
        return userAdminService.update(id, request);
    }

    @PostMapping("/{id}/reset-password")
    public ResponseEntity<Void> resetPassword(@PathVariable long id,
                                              @Valid @RequestBody ResetPasswordRequest request,
                                              BindingResult bindingResult) {
        if (bindingResult.hasErrors()) {
            throw new ApiException(ErrorCode.AUTH_1002, "新密码不符合安全策略", ValidationErrors.from(bindingResult));
        }
        userAdminService.resetPassword(id, request);
        return ResponseEntity.noContent().build();
    }
}
