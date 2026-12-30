package com.sae.auth.infra;

import com.sae.auth.domain.PasswordPolicy;
import com.sae.auth.domain.Role;
import com.sae.auth.infra.AppUserRepository;
import java.util.List;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * 初始管理员（首次启动且 app_user 为空时）：
 * 读取 SAE_ADMIN_USERNAME / SAE_ADMIN_INITIAL_PASSWORD（.env 或环境变量），缺失或不符策略则 fail fast；
 * 不生成默认密码、不把密码写日志。创建后 must_change_password=true，首次登录强制改密。
 * 已有任何用户时直接跳过（幂等）。创建完成后建议从 .env 删除初始密码（见 README）。
 */
@Component
public class AdminInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminInitializer.class);
    private static final Pattern USERNAME_PATTERN = Pattern.compile("^[A-Za-z0-9_.-]{3,32}$");

    private final AppUserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final String adminUsername;
    private final String adminInitialPassword;

    public AdminInitializer(AppUserRepository users, PasswordEncoder passwordEncoder,
                            @Value("${sae.auth.admin-username:${SAE_ADMIN_USERNAME:}}") String adminUsername,
                            @Value("${sae.auth.admin-initial-password:${SAE_ADMIN_INITIAL_PASSWORD:}}") String adminInitialPassword) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.adminUsername = adminUsername;
        this.adminInitialPassword = adminInitialPassword;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (users.countAll() > 0) {
            return;
        }
        if (adminUsername == null || adminUsername.isBlank()
                || adminInitialPassword == null || adminInitialPassword.isBlank()) {
            throw new IllegalStateException("首次启动需要初始化管理员账号：请设置环境变量 SAE_ADMIN_USERNAME 与 "
                    + "SAE_ADMIN_INITIAL_PASSWORD（参考 .env.example）后重启；系统不提供默认密码。");
        }
        String username = adminUsername.trim();
        if (!USERNAME_PATTERN.matcher(username).matches()) {
            throw new IllegalStateException("SAE_ADMIN_USERNAME 格式不合法：需为 3–32 位字母、数字、下划线、点或短横线");
        }
        List<String> violations = PasswordPolicy.violations(adminInitialPassword, username, null);
        if (!violations.isEmpty()) {
            throw new IllegalStateException("SAE_ADMIN_INITIAL_PASSWORD 不符合密码策略：" + String.join("；", violations));
        }
        try {
            users.insert(username, passwordEncoder.encode(adminInitialPassword), "系统管理员", Role.ADMIN, true);
            log.info("已创建初始管理员账号 {}（首次登录必须修改密码；请随后从 .env 移除 SAE_ADMIN_INITIAL_PASSWORD）", username);
        } catch (DuplicateKeyException ex) {
            log.info("初始管理员账号已存在，跳过初始化");
        }
    }
}
