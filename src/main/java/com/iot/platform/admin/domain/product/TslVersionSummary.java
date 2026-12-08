package com.iot.platform.admin.domain.product;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;

/**
 * 物模型历史版本快照视图对象
 */
public record TslVersionSummary(
        @JsonProperty("version_id") Long versionId,
        @JsonProperty("product_key") String productKey,
        String version,
        String status,
        @JsonProperty("release_notes") String releaseNotes,
        @JsonProperty("published_by") String publishedBy,
        @JsonProperty("is_current") boolean isCurrent,
        @JsonProperty("thing_model") JsonNode thingModel,
        @JsonProperty("created_at") Instant createdAt
) {
}
