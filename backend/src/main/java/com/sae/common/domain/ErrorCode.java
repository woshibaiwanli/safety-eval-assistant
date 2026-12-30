package com.sae.common.domain;

/**
 * 错误码目录（M1 冻结部分，命名规则见 docs/05-错误码约定.md）。
 *
 * <p>命名：{@code SAE-<DOMAIN>-<4位>}；首位 1=入参/校验、2=业务态、3=权限与安全、4=外部/资源、5=系统。
 * 纯 Java 枚举（只存 int 状态码），不依赖 Spring，便于 domain 层直接抛出。</p>
 */
public enum ErrorCode {

    // ---------- 系统（SYS） ----------
    SYS_1001("SAE-SYS-1001", 400, "请求参数不合法"),
    SYS_1002("SAE-SYS-1002", 400, "参数格式不合法"),
    SYS_4001("SAE-SYS-4001", 404, "资源不存在"),
    SYS_4002("SAE-SYS-4002", 405, "请求方法不支持"),
    SYS_5000("SAE-SYS-5000", 500, "系统内部错误"),

    // ---------- 认证与权限（AUTH） ----------
    AUTH_1001("SAE-AUTH-1001", 400, "用户名或密码格式不合法"),
    AUTH_1002("SAE-AUTH-1002", 400, "密码不符合安全策略"),
    AUTH_1003("SAE-AUTH-1003", 400, "原密码不正确"),
    AUTH_2001("SAE-AUTH-2001", 403, "账号已停用"),
    AUTH_2002("SAE-AUTH-2002", 403, "首次登录或密码被重置后必须先修改密码"),
    AUTH_2003("SAE-AUTH-2003", 409, "不能对当前登录的管理员账号执行该操作"),
    AUTH_2004("SAE-AUTH-2004", 409, "用户名已存在"),
    AUTH_3001("SAE-AUTH-3001", 401, "未登录或会话已失效"),
    AUTH_3002("SAE-AUTH-3002", 403, "CSRF 校验失败"),
    AUTH_3003("SAE-AUTH-3003", 403, "角色无权访问"),
    AUTH_3004("SAE-AUTH-3004", 429, "登录失败次数过多，请稍后再试"),
    AUTH_3005("SAE-AUTH-3005", 401, "用户名或密码错误"),
    AUTH_4001("SAE-AUTH-4001", 404, "用户不存在"),

    // ---------- 项目与企业档案（PROJ） ----------
    PROJ_1001("SAE-PROJ-1001", 400, "项目或企业档案字段校验失败"),
    PROJ_2001("SAE-PROJ-2001", 404, "项目或企业档案不存在或无权访问"),
    PROJ_2002("SAE-PROJ-2002", 409, "版本冲突，资源已被他人修改"),
    PROJ_2003("SAE-PROJ-2003", 409, "项目编号已存在");

    private final String code;
    private final int httpStatus;
    private final String title;

    ErrorCode(String code, int httpStatus, String title) {
        this.code = code;
        this.httpStatus = httpStatus;
        this.title = title;
    }

    public String code() {
        return code;
    }

    public int httpStatus() {
        return httpStatus;
    }

    public String title() {
        return title;
    }
}
