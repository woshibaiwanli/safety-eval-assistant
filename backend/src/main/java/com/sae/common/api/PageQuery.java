package com.sae.common.api;

import com.sae.common.domain.ApiException;
import com.sae.common.domain.ErrorCode;
import com.sae.common.domain.FieldErrorItem;
import java.util.List;

/** 分页参数：page 从 1 起；pageSize 默认 20、上限 50（超限 400 SAE-SYS-1001，不静默截断）。 */
public record PageQuery(int page, int pageSize) {

    public static final int DEFAULT_PAGE_SIZE = 20;
    public static final int MAX_PAGE_SIZE = 50;

    public static PageQuery of(Integer page, Integer pageSize) {
        int p = page == null ? 1 : page;
        int size = pageSize == null ? DEFAULT_PAGE_SIZE : pageSize;
        if (p < 1) {
            throw new ApiException(ErrorCode.SYS_1001, "page 必须大于等于 1",
                    List.of(new FieldErrorItem("page", p, "必须 ≥ 1")));
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new ApiException(ErrorCode.SYS_1001, "pageSize 取值范围为 1–" + MAX_PAGE_SIZE,
                    List.of(new FieldErrorItem("pageSize", size, "必须在 1–" + MAX_PAGE_SIZE + " 之间")));
        }
        return new PageQuery(p, size);
    }

    public long offset() {
        return (long) (page - 1) * pageSize;
    }
}
