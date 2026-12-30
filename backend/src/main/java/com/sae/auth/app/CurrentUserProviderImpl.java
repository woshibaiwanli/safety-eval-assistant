package com.sae.auth.app;

import com.sae.auth.api.CurrentUser;
import com.sae.auth.api.CurrentUserProvider;
import com.sae.auth.domain.Role;
import com.sae.auth.domain.SaePrincipal;
import com.sae.common.domain.ApiException;
import com.sae.common.domain.ErrorCode;
import java.util.List;
import java.util.Optional;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/** 从 SecurityContext 读取当前用户（不查库；会话有效性已由 SessionGuardFilter 校验）。 */
@Component
public class CurrentUserProviderImpl implements CurrentUserProvider {

    @Override
    public CurrentUser requireCurrent() {
        return findCurrent().orElseThrow(() -> new ApiException(ErrorCode.AUTH_3001, "未登录或会话已失效，请重新登录"));
    }

    @Override
    public Optional<CurrentUser> findCurrent() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || !(auth.getPrincipal() instanceof SaePrincipal principal)) {
            return Optional.empty();
        }
        return Optional.of(toCurrentUser(principal));
    }

    @Override
    public boolean hasRole(Role role) {
        return findCurrent().map(u -> u.roles().contains(role.name())).orElse(false);
    }

    public static CurrentUser toCurrentUser(SaePrincipal principal) {
        return new CurrentUser(
                String.valueOf(principal.userId()),
                principal.username(),
                principal.displayName(),
                List.of(principal.role().name()),
                principal.mustChangePassword(),
                principal.sessionEpoch());
    }
}
