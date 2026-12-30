package com.sae.auth.app;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 登录失败限速（单实例内存计数，ADR-0009/0014）：key = username|clientIp；
 * 连续失败达阈值后锁定一段时间，锁定期间直接 429（不查库、不比对哈希）。
 * 取舍：重启清零、多实例不共享；它只用于防暴力破解，正确性不依赖它（密码校验与审计仍照常）。
 */
@Component
public class LoginThrottle {

    private final int maxFailures;
    private final Duration lockDuration;
    private final Cache<String, AtomicInteger> failures;
    private final Cache<String, Instant> locks;

    public LoginThrottle(
            @Value("${sae.security.login-max-failures:5}") int maxFailures,
            @Value("${sae.security.lock-minutes:15}") long lockMinutes) {
        this.maxFailures = maxFailures;
        this.lockDuration = Duration.ofMinutes(lockMinutes);
        this.failures = Caffeine.newBuilder()
                .maximumSize(10_000)
                .expireAfterWrite(lockDuration)
                .build();
        this.locks = Caffeine.newBuilder()
                .maximumSize(10_000)
                .expireAfterWrite(lockDuration)
                .build();
    }

    public boolean isLocked(String key) {
        Instant until = locks.getIfPresent(key);
        if (until == null) {
            return false;
        }
        if (until.isAfter(Instant.now())) {
            return true;
        }
        locks.invalidate(key);
        return false;
    }

    public void onFailure(String key) {
        AtomicInteger counter = failures.get(key, k -> new AtomicInteger());
        if (counter.incrementAndGet() >= maxFailures) {
            locks.put(key, Instant.now().plus(lockDuration));
            failures.invalidate(key);
        }
    }

    public void onSuccess(String key) {
        failures.invalidate(key);
        locks.invalidate(key);
    }

    public int maxFailures() {
        return maxFailures;
    }

    public Duration lockDuration() {
        return lockDuration;
    }

    /** 测试隔离用：清空所有计数与锁定（生产代码不调用）。 */
    public void clear() {
        failures.invalidateAll();
        locks.invalidateAll();
    }
}
