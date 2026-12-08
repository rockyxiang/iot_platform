package com.iot.platform.admin.domain.device;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;

/**
 * 网关挂载子设备查询视图对象
 */
public record SubDeviceSummary(
        @JsonProperty("device_id") String deviceId,
        @JsonProperty("project_id") String projectId,
        @JsonProperty("product_key") String productKey,
        @JsonProperty("device_key") String deviceKey,
        String name,
        @JsonProperty("online_status") boolean onlineStatus,
        @JsonProperty("last_seen_at") Instant lastSeenAt,
        @JsonProperty("shadow_reported") JsonNode shadowReported
) {
}
