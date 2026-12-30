package com.sae.auth.app;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class LoginThrottleTest {

    @Test
    void locksAfterConfiguredFailuresAndIgnoresOtherKeys() {
        LoginThrottle throttle = new LoginThrottle(5, 15);
        String key = "admin|127.0.0.1";
        for (int i = 0; i < 4; i++) {
            throttle.onFailure(key);
            assertThat(throttle.isLocked(key)).as("第 %d 次失败后尚未锁定", i + 1).isFalse();
        }
        throttle.onFailure(key);
        assertThat(throttle.isLocked(key)).isTrue();
        assertThat(throttle.isLocked("assessor|127.0.0.1")).isFalse();
    }

    @Test
    void successClearsFailureCounterAndLock() {
        LoginThrottle throttle = new LoginThrottle(3, 15);
        String key = "admin|10.0.0.1";
        throttle.onFailure(key);
        throttle.onFailure(key);
        throttle.onSuccess(key);
        // 计数被清零：再失败 2 次仍未锁定
        throttle.onFailure(key);
        throttle.onFailure(key);
        assertThat(throttle.isLocked(key)).isFalse();
        throttle.onFailure(key);
        assertThat(throttle.isLocked(key)).isTrue();
        throttle.onSuccess(key);
        assertThat(throttle.isLocked(key)).isFalse();
    }

    @Test
    void throttleKeyNormalizesUsernameCase() {
        assertThat(AuthAppService.throttleKey("Admin", "1.2.3.4"))
                .isEqualTo(AuthAppService.throttleKey("admin", "1.2.3.4"));
    }
}
