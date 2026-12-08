package com.iot.platform.admin.domain.rule;

import java.util.List;

/**
 * 数据转发规则仓储端口
 */
public interface ForwardRuleRepository {

    List<ForwardRuleSummary> findByScope(String tenantId, String projectId);

    void save(ForwardRule rule);

    boolean delete(String tenantId, String ruleId);
}
