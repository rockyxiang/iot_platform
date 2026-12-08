package com.iot.platform.admin.domain.audit;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;

/**
 * 指令下发审计日志读模型
 */
public record ServiceLogRecord(
        @JsonProperty("req_id") String reqId,
        @JsonProperty("tenant_id") String tenantId,
        @JsonProperty("project_id") String projectId,
        @JsonProperty("product_key") String productKey,
        @JsonProperty("device_key") String deviceKey,
        @JsonProperty("service_id") String serviceId,
        @JsonProperty("input_params") JsonNode inputParams,
        @JsonProperty("output_result") JsonNode outputResult,
        String status,
        @JsonProperty("latency_ms") Integer latencyMs,
        @JsonProperty("created_at") Instant createdAt,
        @JsonProperty("replied_at") Instant repliedAt
) {
}
