package com.sae.auth.api;

import com.sae.auth.domain.Role;
import java.util.Optional;

/** 读取当前请求的登录用户（从 SecurityContext 的 SaePrincipal 转换；不查库）。 */
public interface CurrentUserProvider {

    /** 未登录时抛 401 SAE-AUTH-3001。 */
    CurrentUser requireCurrent();

    Optional<CurrentUser> findCurrent();

    boolean hasRole(Role role);
}
