package com.iot.platform.admin.application;

import com.iot.platform.admin.domain.rule.ForwardRule;
import com.iot.platform.admin.domain.rule.ForwardRuleRepository;
import com.iot.platform.admin.domain.rule.ForwardRuleSummary;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

/**
 * 数据转发规则应用服务
 */
@Service
public class ForwardRuleApplicationService {

    private final ForwardRuleRepository ruleRepository;

    public ForwardRuleApplicationService(ForwardRuleRepository ruleRepository) {
        this.ruleRepository = ruleRepository;
    }

    public List<ForwardRuleSummary> listByScope(String tenantId, String projectId) {
        return ruleRepository.findByScope(tenantId, projectId);
    }

    public ForwardRule create(
            String tenantId,
            String projectId,
            String ruleId,
            String name,
            String productKey,
            String messageType,
            String eventId,
            String targetType,
            Map<String, Object> targetConfig
    ) {
        ForwardRule rule = ForwardRule.create(
                tenantId, projectId, ruleId, name, productKey, messageType, eventId, targetType, targetConfig
        );
        ruleRepository.save(rule);
        return rule;
    }

    public boolean delete(String tenantId, String ruleId) {
        return ruleRepository.delete(tenantId, ruleId);
    }
}
