package com.sae.support;

import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.ObjectMapper;

/**
 * 测试用 HTTP 客户端：模拟浏览器的真实会话与 CSRF 生命周期。
 *
 * <p>行为对齐前端：GET /api/auth/csrf 拿 token → 写请求同时带 XSRF-TOKEN cookie 与
 * X-XSRF-TOKEN 请求头 → 登录后旧 token 作废（需重取）→ 自动跟随服务端新建/失效的 session。</p>
 */
public class TestApi {

    private final MockMvc mvc;
    private final ObjectMapper objectMapper;
    private MockHttpSession session;
    private String csrfToken;
    private MvcResult lastResult;
    private String lastBody = "";

    public TestApi(MockMvc mvc, ObjectMapper objectMapper) {
        this.mvc = mvc;
        this.objectMapper = objectMapper;
    }

    public MockHttpSession session() {
        return session;
    }

    public MvcResult result() {
        return lastResult;
    }

    public MockHttpServletResponse response() {
        return lastResult.getResponse();
    }

    public String body() {
        return lastBody;
    }

    /** 读取上次响应 JSON 的某个 JsonPath（如 "$.code"、"$.items[0].id"）。 */
    public <T> T json(String path) {
        try {
            return JsonPath.read(lastBody, path);
        } catch (Exception ex) {
            throw new IllegalStateException("解析响应失败 path=" + path + " body=" + lastBody, ex);
        }
    }

    public TestApi get(String url) throws Exception {
        return send(MockMvcRequestBuilders.get(url), false, null, null, true);
    }

    public TestApi post(String url, Object body) throws Exception {
        return send(MockMvcRequestBuilders.post(url), true, body, null, true);
    }

    public TestApi patch(String url, Object body, Integer ifMatch) throws Exception {
        return send(MockMvcRequestBuilders.patch(url), true, body, ifMatch == null ? null : String.valueOf(ifMatch), true);
    }

    public TestApi put(String url, Object body, Integer ifMatch) throws Exception {
        return send(MockMvcRequestBuilders.put(url), true, body, ifMatch == null ? null : String.valueOf(ifMatch), true);
    }

    public TestApi delete(String url, Integer ifMatch) throws Exception {
        return send(MockMvcRequestBuilders.delete(url), true, null, ifMatch == null ? null : String.valueOf(ifMatch), true);
    }

    /** multipart/form-data 上传（字段名固定 file，另带 kind 查询参数）；与其它写请求一样带 CSRF。 */
    public TestApi multipart(String url, String filename, String contentType, byte[] content) throws Exception {
        return multipart(url, null, filename, contentType, content);
    }

    /** multipart/form-data 上传（字段名固定 file，带 kind 查询参数，M6 批量整改 REMEDIATION_BATCH 用）。 */
    public TestApi multipart(String url, String kind, String filename, String contentType, byte[] content)
            throws Exception {
        refreshCsrfIfNeeded();
        var builder = MockMvcRequestBuilders.multipart(url)
                .file(new org.springframework.mock.web.MockMultipartFile("file", filename, contentType, content))
                .cookie(new Cookie("XSRF-TOKEN", csrfToken))
                .header("X-XSRF-TOKEN", csrfToken);
        if (kind != null) {
            builder.param("kind", kind);
        }
        if (session != null) {
            builder.session(session);
        }
        MvcResult result = mvc.perform(builder).andReturn();
        lastResult = result;
        lastBody = new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
        attachSession(result);
        return this;
    }

    private void refreshCsrfIfNeeded() throws Exception {
        if (csrfToken == null) {
            refreshCsrf();
        }
    }

    private void attachSession(MvcResult result) {
        try {
            var refreshed = result.getRequest().getSession(false);
            if (refreshed instanceof MockHttpSession mockSession) {
                session = mockSession;
            } else if (refreshed == null) {
                session = null;
            }
        } catch (IllegalStateException ex) {
            session = null;
        }
    }

    /** 不带 CSRF 的写请求：用于验证「缺 CSRF 必须 403 SAE-AUTH-3002」。 */
    public TestApi writeWithoutCsrf(MockHttpServletRequestBuilder builder, Object body) throws Exception {
        return send(builder, false, body, null, true);
    }

    /** GET /api/auth/csrf 重新取令牌（登录/登出后旧令牌失效）。 */
    public TestApi refreshCsrf() throws Exception {
        csrfToken = null;
        send(MockMvcRequestBuilders.get("/api/auth/csrf"), false, null, null, true);
        csrfToken = json("$.token");
        return this;
    }

    /** 登录：取 CSRF → POST /login → 丢弃旧 token（后续写请求自动重取）。 */
    public TestApi login(String username, String password) throws Exception {
        refreshCsrf();
        send(MockMvcRequestBuilders.post("/api/auth/login"), true,
                Map.of("username", username, "password", password), null, true);
        csrfToken = null;
        return this;
    }

    private TestApi send(MockHttpServletRequestBuilder builder, boolean write, Object body, String ifMatch,
                         boolean attachCsrf) throws Exception {
        if (write && attachCsrf) {
            if (csrfToken == null) {
                refreshCsrf();
            }
            builder.cookie(new Cookie("XSRF-TOKEN", csrfToken));
            builder.header("X-XSRF-TOKEN", csrfToken);
        }
        if (ifMatch != null) {
            builder.header("If-Match", ifMatch);
        }
        if (session != null) {
            builder.session(session);
        }
        if (body != null) {
            builder.contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(body));
        }
        MvcResult result = mvc.perform(builder).andReturn();
        lastResult = result;
        lastBody = new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
        try {
            var refreshedSession = result.getRequest().getSession(false);
            if (refreshedSession instanceof MockHttpSession mockSession) {
                session = mockSession;
            } else if (refreshedSession == null) {
                session = null;
            }
        } catch (IllegalStateException ex) {
            // 会话刚被登出/踢下线（invalidate）后访问 session 会抛异常：视为无会话
            session = null;
        }
        return this;
    }
}
