package com.iot.platform.admin.domain.rbac;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * RBAC 角色聚合根
 */
public record Role(
        @JsonProperty("role_key") String roleKey,
        String name,
        String description,
        List<String> permissions,
        boolean builtin
) {
    public static Role create(String roleKey, String name, String description, List<String> permissions, boolean builtin) {
        if (roleKey == null || roleKey.isBlank()) {
            throw new IllegalArgumentException("role_key is required");
        }
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("name is required");
        }
        List<String> safePerms = permissions == null
                ? List.of()
                : permissions.stream().filter(p -> p != null && !p.isBlank()).map(String::trim).distinct().toList();
        return new Role(roleKey.trim(), name.trim(), description, safePerms, builtin);
    }

    public boolean hasPermission(String permissionCode) {
        return permissions != null && permissions.contains(permissionCode);
    }
}
