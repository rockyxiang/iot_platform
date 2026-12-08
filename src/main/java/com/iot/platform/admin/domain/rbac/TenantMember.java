package com.iot.platform.admin.domain.rbac;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.UUID;

/**
 * 租户成员实体（绑定角色与项目空间授权范围）
 */
public record TenantMember(
        @JsonProperty("user_id") String userId,
        @JsonProperty("tenant_id") String tenantId,
        String name,
        String account,
        @JsonProperty("role_key") String roleKey,
        @JsonProperty("project_scope") String projectScope,
        boolean enabled,
        @JsonProperty("created_at") Instant createdAt
) {
    public static TenantMember create(
            String tenantId,
            String name,
            String account,
            String roleKey,
            String projectScope
    ) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("name is required");
        }
        if (account == null || account.isBlank()) {
            throw new IllegalArgumentException("account is required");
        }
        if (roleKey == null || roleKey.isBlank()) {
            throw new IllegalArgumentException("role_key is required");
        }
        String safeScope = (projectScope == null || projectScope.isBlank()) ? "*" : projectScope.trim();
        String uid = "u_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        return new TenantMember(uid, tenantId, name.trim(), account.trim(), roleKey.trim(), safeScope, true, Instant.now());
    }
}
