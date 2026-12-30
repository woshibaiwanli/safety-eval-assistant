package com.sae.auth.app;

import com.sae.audit.api.AuditActions;
import com.sae.audit.api.AuditCategory;
import com.sae.audit.api.AuditRecord;
import com.sae.audit.api.AuditRecorder;
import com.sae.auth.api.AuthService;
import com.sae.auth.api.CurrentUser;
import com.sae.auth.api.CurrentUserProvider;
import com.sae.auth.domain.AppUser;
import com.sae.auth.domain.PasswordPolicy;
import com.sae.auth.domain.SaePrincipal;
import com.sae.auth.infra.AppUserRepository;
import com.sae.common.domain.ApiException;
import com.sae.common.domain.ErrorCode;
import com.sae.common.domain.FieldErrorItem;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.stereotype.Service;

/**
 * 登录 / 当前用户 / 改密 / 登出。
 *
 * <p>会话策略（ADR-0014）：容器内存 HttpSession（cookie 名 SAE_SESSION，HttpOnly+SameSite=Lax）。
 * 登录成功废弃旧 session 新建（会话固定防护），并让旧 XSRF-TOKEN 失效（前端必须重取 /api/auth/csrf）；
 * 改密/停用/角色变更通过 app_user.session_epoch+1 让旧会话立即失效（SessionGuardFilter 每请求比对）。</p>
 */
@Service
public class AuthAppService implements AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthAppService.class);

    public static final String SESSION_COOKIE = "SAE_SESSION";
    public static final String XSRF_COOKIE = "XSRF-TOKEN";
    private static final Pattern USERNAME_PATTERN = Pattern.compile("^[A-Za-z0-9_.-]{3,32}$");
    /** 用户不存在时也做一次 BCrypt 比对，降低用户名枚举的时序差异（值本身永远不匹配）。 */
    private static final String DUMMY_BCRYPT_HASH =
            "$2a$12$C6UzMDM.H6dfI/f/IKcEeO7ZQ9k1V7YF5oNq0zJ8xj0tXmQ0eF3K2";

    private final AppUserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final LoginThrottle throttle;
    private final AuditRecorder audit;
    private final CurrentUserProvider currentUserProvider;
    private final SecurityContextRepository securityContextRepository = new HttpSessionSecurityContextRepository();

    public AuthAppService(AppUserRepository users, PasswordEncoder passwordEncoder, LoginThrottle throttle,
                          AuditRecorder audit, CurrentUserProvider currentUserProvider) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.throttle = throttle;
        this.audit = audit;
        this.currentUserProvider = currentUserProvider;
    }

    @Override
    public CurrentUser login(String username, String password, String clientIp,
                             HttpServletRequest request, HttpServletResponse response) {
        validateLoginInput(username, password);
        String uname = username.trim();
        String throttleKey = throttleKey(uname, clientIp);

        if (throttle.isLocked(throttleKey)) {
            safeAudit(AuditRecord.of(AuditCategory.SECURITY, AuditActions.AUTH_LOGIN_BLOCKED, null, uname,
                    "USER", null, "登录失败次数过多，本次尝试被限速拦截"));
            throw new ApiException(ErrorCode.AUTH_3004, "登录失败次数过多，请稍后再试");
        }

        AppUser user = users.findByUsername(uname).orElse(null);
        if (user == null) {
            passwordEncoder.matches(password, DUMMY_BCRYPT_HASH);
            throttle.onFailure(throttleKey);
            safeAudit(AuditRecord.of(AuditCategory.SECURITY, AuditActions.AUTH_LOGIN_FAILED, null, uname,
                    "USER", null, "登录失败：用户名或密码错误"));
            throw new ApiException(ErrorCode.AUTH_3005, "用户名或密码错误");
        }
        if (!passwordEncoder.matches(password, user.passwordHash())) {
            throttle.onFailure(throttleKey);
            safeAudit(AuditRecord.of(AuditCategory.SECURITY, AuditActions.AUTH_LOGIN_FAILED, user.id(), user.username(),
                    "USER", String.valueOf(user.id()), "登录失败：密码错误"));
            throw new ApiException(ErrorCode.AUTH_3005, "用户名或密码错误");
        }
        if (!user.active()) {
            safeAudit(AuditRecord.of(AuditCategory.SECURITY, AuditActions.AUTH_LOGIN_FAILED, user.id(), user.username(),
                    "USER", String.valueOf(user.id()), "登录失败：账号已停用"));
            throw new ApiException(ErrorCode.AUTH_2001, "账号已停用，请联系管理员");
        }

        throttle.onSuccess(throttleKey);

        // 会话固定防护：废弃可能存在的旧 session，新建 session 后再写入 SecurityContext
        HttpSession existing = request.getSession(false);
        if (existing != null) {
            existing.invalidate();
        }
        HttpSession session = request.getSession(true);
        SaePrincipal principal = new SaePrincipal(
                user.id(), user.username(), user.displayName(), user.role(),
                user.mustChangePassword(), user.sessionEpoch());
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authenticated(principal));
        SecurityContextHolder.setContext(context);
        securityContextRepository.saveContext(context, request, response);

        // 旧 CSRF token 随登录失效：清掉 XSRF-TOKEN cookie，前端必须重新 GET /api/auth/csrf
        expireCookie(response, XSRF_COOKIE);

        safeAudit(AuditRecord.of(AuditCategory.SECURITY, AuditActions.AUTH_LOGIN_SUCCESS, user.id(), user.username(),
                "USER", String.valueOf(user.id()), "登录成功"));
        return CurrentUserProviderImpl.toCurrentUser(principal);
    }

    @Override
    public CurrentUser me() {
        return currentUserProvider.requireCurrent();
    }

    @Override
    public void changePassword(String oldPassword, String newPassword,
                               HttpServletRequest request, HttpServletResponse response) {
        CurrentUser current = currentUserProvider.requireCurrent();
        AppUser user = users.findById(Long.parseLong(current.userId()))
                .orElseThrow(() -> new ApiException(ErrorCode.AUTH_3001, "未登录或会话已失效，请重新登录"));

        if (oldPassword == null || oldPassword.isEmpty()) {
            throw new ApiException(ErrorCode.AUTH_1001, "请输入原密码",
                    List.of(FieldErrorItem.of("oldPassword", "原密码不能为空")));
        }
        if (!passwordEncoder.matches(oldPassword, user.passwordHash())) {
            throw new ApiException(ErrorCode.AUTH_1003, "原密码不正确",
                    List.of(FieldErrorItem.of("oldPassword", "原密码不正确")));
        }
        List<String> violations = PasswordPolicy.violations(newPassword, user.username(), oldPassword);
        if (!violations.isEmpty()) {
            List<FieldErrorItem> errors = new ArrayList<>();
            for (String reason : violations) {
                errors.add(FieldErrorItem.of("newPassword", reason));
            }
            throw new ApiException(ErrorCode.AUTH_1002, "新密码不符合安全策略：" + violations.get(0), errors);
        }

        AppUser updated = users.updateOwnPassword(user.id(), passwordEncoder.encode(newPassword))
                .orElseThrow(() -> new ApiException(ErrorCode.AUTH_3001, "未登录或会话已失效，请重新登录"));

        // 当前会话继续有效：把会话里的主体更新为新的 sessionEpoch 与 mustChangePassword=false
        SaePrincipal principal = new SaePrincipal(
                updated.id(), updated.username(), updated.displayName(), updated.role(),
                false, updated.sessionEpoch());
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authenticated(principal));
        SecurityContextHolder.setContext(context);
        securityContextRepository.saveContext(context, request, response);

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("sessionEpoch", updated.sessionEpoch());
        audit.record(new AuditRecord(AuditCategory.SECURITY, AuditActions.AUTH_PASSWORD_CHANGED,
                updated.id(), updated.username(), "USER", String.valueOf(updated.id()), "用户修改了自己的密码", detail));
    }

    @Override
    public void logout(HttpServletRequest request, HttpServletResponse response) {
        var current = currentUserProvider.findCurrent();
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.invalidate();
        }
        SecurityContextHolder.clearContext();
        expireCookie(response, XSRF_COOKIE);
        expireCookie(response, SESSION_COOKIE);
        if (current.isPresent()) {
            CurrentUser user = current.get();
            safeAudit(AuditRecord.of(AuditCategory.SECURITY, AuditActions.AUTH_LOGOUT,
                    Long.parseLong(user.userId()), user.username(), "USER", user.userId(), "退出登录"));
        }
    }

    private void validateLoginInput(String username, String password) {
        List<FieldErrorItem> errors = new ArrayList<>();
        if (username == null || username.isBlank()) {
            errors.add(FieldErrorItem.of("username", "用户名不能为空"));
        } else if (!USERNAME_PATTERN.matcher(username.trim()).matches()) {
            errors.add(new FieldErrorItem("username", username, "用户名格式不合法（3–32 位字母、数字、下划线、点或短横线）"));
        }
        if (password == null || password.isEmpty()) {
            errors.add(FieldErrorItem.of("password", "密码不能为空"));
        } else if (password.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72) {
            errors.add(FieldErrorItem.of("password", "密码过长"));
        }
        if (!errors.isEmpty()) {
            throw new ApiException(ErrorCode.AUTH_1001, "用户名或密码格式不合法", errors);
        }
    }

    private static UsernamePasswordAuthenticationToken authenticated(SaePrincipal principal) {
        return UsernamePasswordAuthenticationToken.authenticated(
                principal, null, List.of(new SimpleGrantedAuthority(principal.authority())));
    }

    static String throttleKey(String username, String clientIp) {
        return username.toLowerCase(java.util.Locale.ROOT) + "|" + (clientIp == null ? "unknown" : clientIp);
    }

    static void expireCookie(HttpServletResponse response, String name) {
        ResponseCookie cookie = ResponseCookie.from(name, "")
                .path("/")
                .maxAge(Duration.ZERO)
                .httpOnly(false)
                .sameSite("Lax")
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    /** 安全事件审计失败不能把 401/429 变成 500：记录日志后继续抛出原业务异常。 */
    private void safeAudit(AuditRecord record) {
        try {
            audit.record(record);
        } catch (RuntimeException ex) {
            log.error("写入安全审计失败 type={} msg={}", record.type(), ex.getMessage(), ex);
        }
    }
}
