package com.sae.common.api;

import java.util.List;

/** 列表统一分页体：{items, page, pageSize, total, totalPages}；items 永不为 null。 */
public record PageResponse<T>(List<T> items, int page, int pageSize, long total, int totalPages) {

    public static <T> PageResponse<T> of(List<T> items, PageQuery query, long total) {
        int totalPages = total == 0 ? 0 : (int) Math.ceil(total / (double) query.pageSize());
        return new PageResponse<>(items == null ? List.of() : items, query.page(), query.pageSize(), total, totalPages);
    }
}
