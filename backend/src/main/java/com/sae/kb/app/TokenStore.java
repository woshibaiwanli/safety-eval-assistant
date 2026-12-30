package com.sae.kb.app;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * 一次性确认令牌存储（进程内）：发布校验令牌与停用/替代确认令牌共用。
 *
 * <p>为什么放内存：M2 单实例部署，令牌 TTL 短（发布校验 30 分钟、停用确认 5 分钟），重启后令牌失效可接受
 * （前端重新调 publish-check / deactivate-preview 即可），避免为短命令牌建表。令牌为 32 字节随机数的
 * URL-safe Base64（无填充）；消费即删除，重复使用返回 null。</p>
 */
@Component
public class TokenStore {

    private static final ZoneOffset DISPLAY_OFFSET = ZoneOffset.ofHours(8);

    private record Entry(String scope, Map<String, String> payload, Instant expiresAt) {
    }

    private final ConcurrentHashMap<String, Entry> entries = new ConcurrentHashMap<>();
    private final SecureRandom random = new SecureRandom();

    /**
     * 签发令牌。
     *
     * @param scope   作用域（如 "publish:12" / "deactivate:12"），消费时必须一致
     * @param ttl     有效期
     * @param payload 随令牌保存的字符串参数（如 action/target）
     * @return 令牌字符串
     */
    public String issue(String scope, Duration ttl, Map<String, String> payload) {
        purgeExpired();
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        Map<String, String> copy = payload == null ? Map.of() : Map.copyOf(payload);
        entries.put(token, new Entry(scope, copy, Instant.now().plus(ttl)));
        return token;
    }

    /**
     * 消费令牌：不存在 / scope 不符 / 已过期 → 返回 null（过期条目顺手清理）；成功则删除并返回 payload。
     *
     * @return 令牌携带的 payload；无效时返回 null
     */
    public Map<String, String> consume(String scope, String token) {
        if (scope == null || token == null || token.isBlank()) {
            return null;
        }
        String key = token.trim();
        Entry entry = entries.get(key);
        if (entry == null || !entry.scope().equals(scope)) {
            return null;
        }
        if (!entries.remove(key, entry)) {
            // 并发下已被其它请求消费
            return null;
        }
        if (entry.expiresAt().isBefore(Instant.now())) {
            return null;
        }
        return entry.payload();
    }

    /** 查询令牌过期时间（东八区）；不存在返回 null。用于出参 expiresAt。 */
    public OffsetDateTime expiresAt(String token) {
        if (token == null) {
            return null;
        }
        Entry entry = entries.get(token);
        return entry == null ? null : entry.expiresAt().atOffset(DISPLAY_OFFSET);
    }

    private void purgeExpired() {
        Instant now = Instant.now();
        entries.entrySet().removeIf(e -> e.getValue().expiresAt().isBefore(now));
    }
}
