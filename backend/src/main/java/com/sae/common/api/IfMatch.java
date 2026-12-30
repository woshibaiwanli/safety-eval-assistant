package com.sae.common.api;

import com.sae.common.domain.ApiException;
import com.sae.common.domain.ErrorCode;
import com.sae.common.domain.FieldErrorItem;
import java.util.List;

/**
 * If-Match 乐观锁版本头解析。
 *
 * <p>统一规则（docs/00 3.5）：凡资源体带 version 字段，其写操作必须带 {@code If-Match: <version>}；
 * 缺失或不合法 → 400 SAE-SYS-1001，避免"漏传即无锁"。</p>
 */
public final class IfMatch {

    private IfMatch() {
    }

    public static int require(String headerValue) {
        if (headerValue == null || headerValue.isBlank()) {
            throw new ApiException(ErrorCode.SYS_1001, "缺少 If-Match 请求头（资源版本号）",
                    List.of(FieldErrorItem.of("If-Match", "必填，值为资源当前的 version")));
        }
        String raw = headerValue.trim();
        if (raw.length() >= 2 && raw.startsWith("\"") && raw.endsWith("\"")) {
            raw = raw.substring(1, raw.length() - 1);
        }
        try {
            int version = Integer.parseInt(raw);
            if (version < 0) {
                throw new NumberFormatException("negative");
            }
            return version;
        } catch (NumberFormatException ex) {
            throw new ApiException(ErrorCode.SYS_1001, "If-Match 必须是资源当前的整数版本号",
                    List.of(new FieldErrorItem("If-Match", headerValue, "必须是非负整数")));
        }
    }
}
