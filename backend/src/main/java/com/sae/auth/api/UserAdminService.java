package com.sae.auth.api;

import com.sae.auth.api.dto.CreateUserRequest;
import com.sae.auth.api.dto.ResetPasswordRequest;
import com.sae.auth.api.dto.UpdateUserRequest;
import com.sae.auth.api.dto.UserDto;
import com.sae.auth.api.dto.UserListQuery;
import com.sae.common.api.PageResponse;

/** 用户管理端口（仅 ADMIN；由控制器 @PreAuthorize 拦截）。 */
public interface UserAdminService {

    PageResponse<UserDto> list(UserListQuery query);

    UserDto create(CreateUserRequest request);

    UserDto update(long userId, UpdateUserRequest request);

    void resetPassword(long userId, ResetPasswordRequest request);
}
