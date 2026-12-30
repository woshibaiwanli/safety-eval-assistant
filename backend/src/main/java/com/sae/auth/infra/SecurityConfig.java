package com.sae.auth.infra;

import com.sae.common.api.ProblemResponseWriter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;

/**
 * Spring Security 7 配置（会话 + CSRF + RBAC），全部 lambda DSL：
 * - 会话：容器内存 HttpSession（ADR-0014），cookie 名 SAE_SESSION 在 application.yml 配置；
 * - CSRF：CookieCsrfTokenRepository（XSRF-TOKEN / X-XSRF-TOKEN）+ 明文令牌处理器；所有写请求强制校验（含 login/logout）；
 * - 401/403 统一 Problem Details；角色校验由 @PreAuthorize（@EnableMethodSecurity）完成，失败走 AccessDeniedHandler；
 * - 必需的放行白名单只有：csrf、login、字典、ai-config、健康探针、接口文档、/error。
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    public SecurityFilterChain apiSecurityFilterChain(HttpSecurity http, AppUserRepository users,
                                                      ProblemResponseWriter problemWriter) throws Exception {
        CookieCsrfTokenRepository csrfRepository = CookieCsrfTokenRepository.withHttpOnlyFalse();
        csrfRepository.setCookieCustomizer(cookie -> cookie.path("/").sameSite("Lax"));
        // 纯 Cookie 双提交：前端从 XSRF-TOKEN cookie 取值放 X-XSRF-TOKEN 头；不用 XOR 掩码（不往 HTML 里渲染 token，掩码无收益且会让响应体与 cookie 值不一致）
        CsrfTokenRequestAttributeHandler csrfHandler = new CsrfTokenRequestAttributeHandler();

        http
                .csrf(csrf -> csrf
                        .csrfTokenRepository(csrfRepository)
                        .csrfTokenRequestHandler(csrfHandler))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(
                                "/api/auth/csrf",
                                "/api/auth/login",
                                "/api/meta/dictionaries",
                                "/api/system/ai-config").permitAll()
                        .requestMatchers("/actuator/health", "/actuator/health/**", "/actuator/info").permitAll()
                        .requestMatchers("/v3/api-docs", "/v3/api-docs/**", "/swagger-ui.html", "/swagger-ui/**")
                        .permitAll()
                        .requestMatchers("/error").permitAll()
                        .anyRequest().authenticated())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED))
                .requestCache(cache -> cache.disable())
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint(new RestAuthenticationEntryPoint(problemWriter))
                        .accessDeniedHandler(new RestAccessDeniedHandler(problemWriter)))
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .addFilterAfter(new SessionGuardFilter(users, problemWriter), SecurityContextHolderFilter.class);
        return http.build();
    }
}
