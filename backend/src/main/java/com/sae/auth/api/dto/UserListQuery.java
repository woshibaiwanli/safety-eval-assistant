package com.sae.auth.api.dto;

import com.sae.auth.domain.Role;
import com.sae.auth.domain.UserStatus;
import com.sae.common.api.PageQuery;

/** 用户列表查询条件。 */
public record UserListQuery(PageQuery page, String keyword, Role role, UserStatus status) {
}
