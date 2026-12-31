package com.sae.rule.app;

import com.sae.rule.api.RuleQueryPort;
import com.sae.rule.domain.RuleSummaryFormatter;
import com.sae.rule.infra.RuleQueryRepository;
import com.sae.rule.infra.RuleQueryRepository.LinkedRuleRow;
import java.util.Collection;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 规则只读端口实现：只暴露“已发布且当前”的规则，summary 为已格式化的中文计分口径（见 {@link RuleSummaryFormatter}）。
 */
@Service
public class RuleQueryPortImpl implements RuleQueryPort {

    private final RuleQueryRepository repository;

    public RuleQueryPortImpl(RuleQueryRepository repository) {
        this.repository = repository;
    }

    @Override
    @Transactional(readOnly = true)
    public List<LinkedRule> findLinkedRules(Collection<Long> clauseIds) {
        if (clauseIds == null || clauseIds.isEmpty()) {
            return List.of();
        }
        return repository.findPublishedCurrentByClauseIds(clauseIds).stream()
                .map(RuleQueryPortImpl::toLinkedRule)
                .toList();
    }

    private static LinkedRule toLinkedRule(LinkedRuleRow row) {
        String summary = RuleSummaryFormatter.format(row.calcMode(), row.scoringUnit(), row.unitPoints(),
                row.rangeMin(), row.rangeMax(), row.stepTiers(), row.maxPoints());
        return new LinkedRule(row.ruleId(), row.ruleCode(), row.ruleVersion(), row.title(), row.level(), summary);
    }
}
