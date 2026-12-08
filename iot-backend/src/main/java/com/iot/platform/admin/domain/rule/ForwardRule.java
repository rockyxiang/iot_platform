package com.iot.platform.admin.domain.rule;

import java.util.Map;
import java.util.Set;

/**
 * 数据转发规则聚合根
 */
public record ForwardRule(
        String ruleId,
        String tenantId,
        String projectId,
        String name,
        String productKey,
        String messageType,
        String eventId,
        String targetType,
        Map<String, Object> targetConfig
) {
    private static final Set<String> ALLOWED_TARGETS = Set.of("WEBHOOK", "REDIS_STREAM");

    public static ForwardRule create(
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
        if (ruleId == null || ruleId.isBlank() || name == null || name.isBlank()) {
            throw new IllegalArgumentException("rule_id and name are required");
        }
        if (targetType == null || !ALLOWED_TARGETS.contains(targetType.trim().toUpperCase())) {
            throw new IllegalArgumentException("target_type must be WEBHOOK or REDIS_STREAM");
        }
        if (targetConfig == null || targetConfig.isEmpty()) {
            throw new IllegalArgumentException("target_config is required");
        }
        return new ForwardRule(
                ruleId.trim(),
                tenantId,
                (projectId != null && !projectId.isBlank()) ? projectId.trim() : null,
                name.trim(),
                (productKey != null && !productKey.isBlank()) ? productKey.trim() : "*",
                (messageType != null && !messageType.isBlank()) ? messageType.trim().toUpperCase() : "*",
                (eventId != null && !eventId.isBlank()) ? eventId.trim() : "*",
                targetType.trim().toUpperCase(),
                targetConfig
        );
    }
}
