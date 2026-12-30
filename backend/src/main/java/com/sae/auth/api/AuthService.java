package com.sae.auth.api;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/** 认证用例端口：登录、当前用户、改密、登出（会话与 CSRF cookie 的处理在本实现内完成）。 */
public interface AuthService {

    CurrentUser login(String username, String password, String clientIp,
                      HttpServletRequest request, HttpServletResponse response);

    CurrentUser me();

    void changePassword(String oldPassword, String newPassword,
                        HttpServletRequest request, HttpServletResponse response);

    void logout(HttpServletRequest request, HttpServletResponse response);
}
