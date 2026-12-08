package com.iot.platform.admin.domain.device;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;

/**
 * 设备列表与影子查询视图对象
 */
public record DeviceSummary(
        @JsonProperty("device_id") String deviceId,
        @JsonProperty("tenant_id") String tenantId,
        @JsonProperty("project_id") String projectId,
        @JsonProperty("product_key") String productKey,
        @JsonProperty("device_key") String deviceKey,
        @JsonProperty("parent_device_id") String parentDeviceId,
        String name,
        boolean enabled,
        @JsonProperty("online_status") boolean onlineStatus,
        @JsonProperty("last_seen_at") Instant lastSeenAt,
        @JsonProperty("shadow_reported") JsonNode shadowReported,
        JsonNode tags
) {
}
