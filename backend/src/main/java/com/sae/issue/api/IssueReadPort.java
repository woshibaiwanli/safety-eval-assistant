package com.sae.issue.api;

import java.math.BigDecimal;

/**
 * 问题单只读端口（M5）：供 remediation 模块生成整改方案时读取问题单核心事实。
 *
 * <p>实现：{@code issue.app.IssueReadPortImpl}（M5 第二批由 backend-issue 提供）；
 * 调用方（remediation）只依赖本接口，不感知 issue 内部实现。</p>
 */
public interface IssueReadPort {

    /**
     * 读取问题单核心事实；问题单不存在或已软删除返回 {@code null}。
     *
     * @param issueId 问题单 id
     */
    IssueFacts issueFacts(long issueId);

    /**
     * 问题单事实快照（生成整改方案的输入；字段都可能为 null，由调用方按"宁缺勿编"处理）。
     *
     * @param issueId        问题单 id
     * @param projectId      所属项目 id
     * @param state          问题单状态（CONFIRMED/PENDING_REVIEW/…）
     * @param evidenceStatus 证据状态（PENDING_EVIDENCE/COMPLETE）
     * @param normalizedText 规范化问题描述
     * @param clauseId       关联条款 id（可空）
     * @param clauseNo       条款号（可空）
     * @param clauseTitle    条款标题（可空）
     * @param clauseExcerpt  条款原文摘录（可空，≤600 字）
     * @param ruleCode       规则编码（可空）
     * @param ruleLevel      规则等级（GENERAL/IMPORTANT/SEVERE，可空）
     * @param ruleSummary    规则摘要（可空，如"固定分 1 分/项，单条上限 2 分"）
     * @param points         扣分（可空=未定）
     * @param pointsState    扣分状态（CALCULATED/PENDING_MANUAL/PENDING_SUPPLEMENT/MANUAL_ADJUSTED）
     * @param defect         事项/缺陷槽值（可空）
     * @param location       地点/设备槽值（可空）
     * @param objectName     对象槽值（可空）
     * @param quantityText   数量描述（如"2 具"，可空）
     * @param createdBy      创建人 userId
     * @param version        乐观锁版本
     */
    record IssueFacts(long issueId, long projectId, String state, String evidenceStatus,
            String normalizedText, Long clauseId, String clauseNo, String clauseTitle, String clauseExcerpt,
            String ruleCode, String ruleLevel, String ruleSummary,
            BigDecimal points, String pointsState,
            String defect, String location, String objectName, String quantityText,
            long createdBy, int version) {
    }
}
