package com.iot.platform.tenant;

/**
 * 基于 ThreadLocal 的多租户 / 项目空间 / 当前操作角色上下文
 */
public final class TenantContext {

    public static final String HEADER_TENANT_ID = "X-Tenant-Id";
    public static final String HEADER_PROJECT_ID = "X-Project-Id";
    public static final String HEADER_ROLE_KEY = "X-Role-Key";

    private static final ThreadLocal<Scope> CURRENT = new ThreadLocal<>();

    private TenantContext() {
    }

    public record Scope(String tenantId, String projectId, String roleKey) {
    }

    public static void set(String tenantId, String projectId, String roleKey) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("tenantId must not be blank");
        }
        String safeProject = (projectId != null && !projectId.isBlank()) ? projectId.trim() : null;
        String safeRole = (roleKey != null && !roleKey.isBlank()) ? roleKey.trim() : "tenant_admin";
        CURRENT.set(new Scope(tenantId.trim(), safeProject, safeRole));
    }

    public static String tenantId() {
        Scope scope = CURRENT.get();
        if (scope == null || scope.tenantId() == null || scope.tenantId().isBlank()) {
            throw new IllegalStateException("Tenant context is not initialized");
        }
        return scope.tenantId();
    }

    public static String projectId() {
        Scope scope = CURRENT.get();
        return (scope != null && scope.projectId() != null && !scope.projectId().isBlank())
                ? scope.projectId()
                : null;
    }

    public static String roleKey() {
        Scope scope = CURRENT.get();
        return (scope != null && scope.roleKey() != null && !scope.roleKey().isBlank())
                ? scope.roleKey()
                : "tenant_admin";
    }

    public static void clear() {
        CURRENT.remove();
    }
}
