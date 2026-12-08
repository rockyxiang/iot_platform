package com.iot.platform.admin.domain.rule;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;

/**
 * 数据转发规则查询视图对象
 */
public record ForwardRuleSummary(
        @JsonProperty("rule_id") String ruleId,
        @JsonProperty("tenant_id") String tenantId,
        @JsonProperty("project_id") String projectId,
        String name,
        @JsonProperty("product_key") String productKey,
        @JsonProperty("message_type") String messageType,
        @JsonProperty("event_id") String eventId,
        @JsonProperty("target_type") String targetType,
        @JsonProperty("target_config") JsonNode targetConfig,
        boolean enabled,
        @JsonProperty("created_at") Instant createdAt
) {
}
