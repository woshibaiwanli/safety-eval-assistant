package com.sae.auth.app;

import com.sae.audit.api.AuditActions;
import com.sae.audit.api.AuditCategory;
import com.sae.audit.api.AuditRecord;
import com.sae.audit.api.AuditRecorder;
import com.sae.auth.api.CurrentUser;
import com.sae.auth.api.CurrentUserProvider;
import com.sae.auth.api.UserAdminService;
import com.sae.auth.api.dto.CreateUserRequest;
import com.sae.auth.api.dto.ResetPasswordRequest;
import com.sae.auth.api.dto.UpdateUserRequest;
import com.sae.auth.api.dto.UserDto;
import com.sae.auth.api.dto.UserListQuery;
import com.sae.auth.domain.AppUser;
import com.sae.auth.domain.PasswordPolicy;
import com.sae.auth.domain.Role;
import com.sae.auth.domain.UserStatus;
import com.sae.auth.infra.AppUserRepository;
import com.sae.common.api.PageQuery;
import com.sae.common.api.PageResponse;
import com.sae.common.domain.ApiException;
import com.sae.common.domain.ErrorCode;
import com.sae.common.domain.FieldErrorItem;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 管理员用户管理：列表、新建（带临时密码）、改资料/角色/状态、重置密码。所有变更写审计；密码永不进日志与响应。 */
@Service
public class UserAdminAppService implements UserAdminService {

    private static final Pattern USERNAME_PATTERN = Pattern.compile("^[A-Za-z0-9_.-]{3,32}$");

    private final AppUserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final CurrentUserProvider currentUserProvider;
    private final AuditRecorder audit;

    public UserAdminAppService(AppUserRepository users, PasswordEncoder passwordEncoder,
                               CurrentUserProvider currentUserProvider, AuditRecorder audit) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.currentUserProvider = currentUserProvider;
        this.audit = audit;
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<UserDto> list(UserListQuery query) {
        PageQuery page = query.page();
        long total = users.count(query.keyword(), query.role(), query.status());
        List<UserDto> items = total == 0
                ? List.of()
                : users.search(query.keyword(), query.role(), query.status(), page.pageSize(), page.offset())
                        .stream().map(UserAdminAppService::toDto).toList();
        return PageResponse.of(items, page, total);
    }

    @Override
    @Transactional
    public UserDto create(CreateUserRequest request) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        String username = request.username() == null ? "" : request.username().trim();
        String displayName = request.displayName() == null ? "" : request.displayName().trim();
        validateUsername(username, "username");
        if (displayName.isEmpty() || displayName.length() > 64) {
            throw new ApiException(ErrorCode.AUTH_1001, "显示名不符合要求",
                    List.of(FieldErrorItem.of("displayName", "显示名不能为空且不超过 64 字")));
        }
        Role role = parseSingleRole(request.roles());

        List<String> violations = PasswordPolicy.violations(request.initialPassword(), username, null);
        if (!violations.isEmpty()) {
            throw new ApiException(ErrorCode.AUTH_1002, "初始密码不符合安全策略：" + violations.get(0),
                    violations.stream().map(r -> FieldErrorItem.of("initialPassword", r)).toList());
        }
        if (users.existsByUsername(username)) {
            throw duplicateUsername(username);
        }
        AppUser saved;
        try {
            saved = users.insert(username, passwordEncoder.encode(request.initialPassword()), displayName, role, true);
        } catch (DuplicateKeyException ex) {
            throw duplicateUsername(username);
        }

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("username", saved.username());
        detail.put("displayName", saved.displayName());
        detail.put("roles", List.of(saved.role().name()));
        audit.record(new AuditRecord(AuditCategory.BUSINESS, AuditActions.USER_CREATED,
                Long.parseLong(actor.userId()), actor.username(), "USER", String.valueOf(saved.id()),
                "新建用户 " + saved.username() + "（" + saved.role().name() + "）", detail));
        return toDto(saved);
    }

    @Override
    @Transactional
    public UserDto update(long userId, UpdateUserRequest request) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        AppUser target = users.findById(userId).orElseThrow(() -> userNotFound(userId));

        String displayName = target.displayName();
        if (request.displayName() != null) {
            displayName = request.displayName().trim();
            if (displayName.isEmpty() || displayName.length() > 64) {
                throw new ApiException(ErrorCode.AUTH_1001, "显示名不符合要求",
                        List.of(FieldErrorItem.of("displayName", "显示名不能为空且不超过 64 字")));
            }
        }
        Role role = request.roles() != null ? parseSingleRole(request.roles()) : target.role();
        UserStatus status = request.status() != null ? parseStatus(request.status()) : target.status();

        boolean roleChanged = role != target.role();
        boolean statusChanged = status != target.status();
        boolean self = String.valueOf(target.id()).equals(actor.userId());
        if (self && (roleChanged || statusChanged)) {
            throw new ApiException(ErrorCode.AUTH_2003, "不能停用或变更当前登录管理员自己的账号状态/角色");
        }

        boolean bumpEpoch = roleChanged || statusChanged;
        AppUser updated = users.updateAdminFields(userId, displayName, role, status, bumpEpoch)
                .orElseThrow(() -> userNotFound(userId));

        Map<String, Object> detail = new LinkedHashMap<>();
        if (!displayName.equals(target.displayName())) {
            detail.put("displayName", Map.of("before", target.displayName(), "after", displayName));
        }
        if (roleChanged) {
            detail.put("role", Map.of("before", target.role().name(), "after", role.name()));
        }
        if (statusChanged) {
            detail.put("status", Map.of("before", target.status().name(), "after", status.name()));
        }
        if (!detail.isEmpty()) {
            detail.put("sessionInvalidated", bumpEpoch);
            audit.record(new AuditRecord(AuditCategory.BUSINESS, AuditActions.USER_UPDATED,
                    Long.parseLong(actor.userId()), actor.username(), "USER", String.valueOf(updated.id()),
                    "修改用户 " + updated.username() + "：" + String.join("/", detail.keySet()), detail));
        }
        return toDto(updated);
    }

    @Override
    @Transactional
    public void resetPassword(long userId, ResetPasswordRequest request) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        AppUser target = users.findById(userId).orElseThrow(() -> userNotFound(userId));

        List<String> violations = PasswordPolicy.violations(request.newPassword(), target.username(), null);
        if (!violations.isEmpty()) {
            throw new ApiException(ErrorCode.AUTH_1002, "新密码不符合安全策略：" + violations.get(0),
                    violations.stream().map(r -> FieldErrorItem.of("newPassword", r)).toList());
        }
        AppUser updated = users.resetPasswordByAdmin(userId, passwordEncoder.encode(request.newPassword()))
                .orElseThrow(() -> userNotFound(userId));

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("sessionEpoch", updated.sessionEpoch());
        detail.put("mustChangePassword", true);
        audit.record(new AuditRecord(AuditCategory.BUSINESS, AuditActions.USER_PASSWORD_RESET,
                Long.parseLong(actor.userId()), actor.username(), "USER", String.valueOf(updated.id()),
                "重置用户 " + updated.username() + " 的密码（旧会话已失效，下次登录须改密）", detail));
    }

    public static UserDto toDto(AppUser user) {
        return new UserDto(
                String.valueOf(user.id()),
                user.username(),
                user.displayName(),
                List.of(user.role().name()),
                user.status().name(),
                user.mustChangePassword(),
                user.createdAt(),
                user.updatedAt());
    }

    private static void validateUsername(String username, String field) {
        if (!USERNAME_PATTERN.matcher(username).matches()) {
            throw new ApiException(ErrorCode.AUTH_1001, "用户名格式不合法",
                    List.of(new FieldErrorItem(field, username, "用户名需为 3–32 位字母、数字、下划线、点或短横线")));
        }
    }

    private static Role parseSingleRole(List<String> roles) {
        if (roles == null || roles.size() != 1 || roles.get(0) == null) {
            throw new ApiException(ErrorCode.AUTH_1001, "角色必须且只能选择一个",
                    List.of(new FieldErrorItem("roles", roles, "必须且只能包含一个角色：ADMIN 或 ASSESSOR")));
        }
        try {
            return Role.valueOf(roles.get(0).trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new ApiException(ErrorCode.AUTH_1001, "角色取值不合法",
                    List.of(new FieldErrorItem("roles", roles, "只允许 ADMIN 或 ASSESSOR")));
        }
    }

    private static UserStatus parseStatus(String raw) {
        try {
            return UserStatus.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new ApiException(ErrorCode.AUTH_1001, "状态取值不合法",
                    List.of(new FieldErrorItem("status", raw, "只允许 ACTIVE 或 DISABLED")));
        }
    }

    private static ApiException duplicateUsername(String username) {
        return new ApiException(ErrorCode.AUTH_2004, "用户名已存在：" + username,
                List.of(new FieldErrorItem("username", username, "DUPLICATE")));
    }

    private static ApiException userNotFound(long userId) {
        return new ApiException(ErrorCode.AUTH_4001, "用户不存在：" + userId);
    }
}
