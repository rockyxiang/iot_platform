-- =====================================================================
-- V7: 开放平台应用级 API Key 表（供上层业务系统 M2M 机对机调用）
-- =====================================================================

CREATE TABLE IF NOT EXISTS iot_app_keys (
    app_key       VARCHAR(128) PRIMARY KEY,
    tenant_id     VARCHAR(64)  NOT NULL REFERENCES iot_tenants(tenant_id),
    name          VARCHAR(100) NOT NULL,
    role_key      VARCHAR(64)  NOT NULL REFERENCES iot_roles(role_key),
    enabled       BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at    TIMESTAMPTZ  DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_app_keys_tenant ON iot_app_keys (tenant_id);

INSERT INTO iot_app_keys (app_key, tenant_id, name, role_key, enabled)
VALUES ('ak_low_altitude_demo_2026', 'tenant_demo', '低空安防业务系统（M2M）', 'ops_engineer', TRUE)
ON CONFLICT (app_key) DO NOTHING;
