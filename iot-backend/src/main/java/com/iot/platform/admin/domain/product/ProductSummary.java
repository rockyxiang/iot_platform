package com.iot.platform.admin.domain.product;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;

/**
 * 产品列表与物模型查询视图对象
 */
public record ProductSummary(
        @JsonProperty("product_key") String productKey,
        @JsonProperty("tenant_id") String tenantId,
        String name,
        @JsonProperty("node_type") String nodeType,
        @JsonProperty("thing_model") JsonNode thingModel,
        String description,
        @JsonProperty("created_at") Instant createdAt
) {
}
