package com.sae.auth.infra;

import com.sae.auth.domain.AppUser;
import com.sae.auth.domain.SaePrincipal;
import com.sae.auth.infra.AppUserRepository;
import com.sae.common.api.ProblemResponseWriter;
import com.sae.common.domain.ErrorCode;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.util.List;
import java.util.Set;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 已登录请求的会话守卫（在 SecurityContextHolderFilter 之后执行）：
 * 1) 每请求比对数据库中的账号状态与 session_epoch：账号被停用/删除或 epoch 变化（改密、重置、改角色）→ 清会话 401；
 * 2) must_change_password=true 时只放行改密相关端点，其余 403 SAE-AUTH-2002。
 * 代价是每请求一次主键查询（单机可忽略）；收益是旧会话"下一次请求即失效"，不依赖 SessionRegistry 与集群广播。
 */
public class SessionGuardFilter extends OncePerRequestFilter {

    private static final Set<String> MUST_CHANGE_PASSWORD_WHITELIST = Set.of(
            "GET /api/auth/me",
            "GET /api/auth/csrf",
            "POST /api/auth/change-password",
            "POST /api/auth/logout");

    private final AppUserRepository users;
    private final ProblemResponseWriter writer;

    public SessionGuardFilter(AppUserRepository users, ProblemResponseWriter writer) {
        this.users = users;
        this.writer = writer;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.isAuthenticated() && auth.getPrincipal() instanceof SaePrincipal principal) {
            AppUser user = users.findById(principal.userId()).orElse(null);
            if (user == null || !user.active() || user.sessionEpoch() != principal.sessionEpoch()) {
                HttpSession session = request.getSession(false);
                if (session != null) {
                    session.invalidate();
                }
                SecurityContextHolder.clearContext();
                writer.write(request, response, ErrorCode.AUTH_3001, "会话已失效，请重新登录", List.of());
                return;
            }
            if (user.mustChangePassword() && !allowedBeforePasswordChange(request)) {
                writer.write(request, response, ErrorCode.AUTH_2002,
                        "首次登录或密码被重置后必须先修改密码", List.of());
                return;
            }
        }
        chain.doFilter(request, response);
    }

    private static boolean allowedBeforePasswordChange(HttpServletRequest request) {
        String key = request.getMethod() + " " + request.getRequestURI();
        return MUST_CHANGE_PASSWORD_WHITELIST.contains(key);
    }
}
