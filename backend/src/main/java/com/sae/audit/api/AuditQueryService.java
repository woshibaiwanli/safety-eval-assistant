package com.sae.audit.api;

import com.sae.common.api.PageResponse;

/** 审计查询端口（ADMIN 使用；M1 仅按时间/分类/类型/操作者/对象过滤）。 */
public interface AuditQueryService {

    PageResponse<AuditEventDto> search(AuditSearchQuery query);
}
