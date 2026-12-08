package com.iot.platform.admin.domain.project;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;

/**
 * 项目空间实体
 */
public record Project(
        @JsonProperty("project_id") String projectId,
        @JsonProperty("tenant_id") String tenantId,
        String name,
        String description,
        @JsonProperty("created_at") Instant createdAt
) {
    public static Project create(String tenantId, String projectId, String name, String description) {
        if (projectId == null || projectId.isBlank()) {
            throw new IllegalArgumentException("project_id is required");
        }
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("name is required");
        }
        return new Project(projectId.trim(), tenantId, name.trim(), description, Instant.now());
    }
}
