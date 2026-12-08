-- =====================================================================
-- V2: RBAC 角色权限与租户成员表 + 预置内置系统角色
-- =====================================================================

CREATE TABLE IF NOT EXISTS iot_roles (
    role_key      VARCHAR(64) PRIMARY KEY,
    name          VARCHAR(100) NOT NULL,
    description   TEXT,
    permissions   TEXT[]       NOT NULL DEFAULT '{}',
    builtin       BOOLEAN      NOT NULL DEFAULT FALSE,
    created_at    TIMESTAMPTZ  DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS iot_users (
    user_id        VARCHAR(64) PRIMARY KEY,
    tenant_id      VARCHAR(64)  NOT NULL REFERENCES iot_tenants(tenant_id),
    name           VARCHAR(100) NOT NULL,
    account        VARCHAR(128) NOT NULL,
    role_key       VARCHAR(64)  NOT NULL REFERENCES iot_roles(role_key),
    project_scope  VARCHAR(64)  NOT NULL DEFAULT '*',
    enabled        BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at     TIMESTAMPTZ  DEFAULT NOW(),
    UNIQUE (tenant_id, account)
);
CREATE INDEX IF NOT EXISTS idx_users_tenant ON iot_users (tenant_id);

INSERT INTO iot_roles (role_key, name, description, permissions, builtin)
VALUES
    ('tenant_admin', '租户管理员', '拥有当前租户下全部管理与控制权限', ARRAY['project:manage','product:write','device:write','device:invoke','rule:manage','log:read','rbac:manage']::text[], TRUE),
    ('ops_engineer', '运维工程师', '负责设备入网、批量导入、远程调试与日志排查', ARRAY['device:write','device:invoke','rule:manage','log:read']::text[], TRUE),
    ('viewer',       '只读观察员', '仅可查看概览、设备影子与日志，禁止写操作与控制下发', ARRAY['log:read']::text[], TRUE)
ON CONFLICT (role_key) DO NOTHING;
