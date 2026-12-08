package com.iot.platform.admin.domain.audit;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;

/**
 * 平台通用事件日志读模型
 */
public record EventLogRecord(
        Instant ts,
        @JsonProperty("tenant_id") String tenantId,
        @JsonProperty("project_id") String projectId,
        @JsonProperty("product_key") String productKey,
        @JsonProperty("device_key") String deviceKey,
        @JsonProperty("event_id") String eventId,
        @JsonProperty("event_level") String eventLevel,
        JsonNode payload
) {
}
