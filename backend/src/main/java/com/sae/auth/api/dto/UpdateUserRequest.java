package com.sae.auth.api.dto;

import java.util.List;

/** 管理员修改用户：字段均可空（null 表示不改）；roles 同新建只允许一个元素；status 为 ACTIVE/DISABLED。 */
public record UpdateUserRequest(String displayName, List<String> roles, String status) {
}
