-- =====================================================================
-- V1: 平台型 IoT 底座核心表结构（多租户 / 项目空间 / 产品TSL / 设备影子 / 通用超表 / 转发规则）
-- =====================================================================

CREATE EXTENSION IF NOT EXISTS timescaledb;
CREATE EXTENSION IF NOT EXISTS postgis;

-- 1. 租户表
CREATE TABLE IF NOT EXISTS iot_tenants (
    tenant_id     VARCHAR(64) PRIMARY KEY,
    name          VARCHAR(100) NOT NULL,
    status        VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE',
    created_at    TIMESTAMPTZ  DEFAULT NOW()
);

-- 2. 项目空间表
CREATE TABLE IF NOT EXISTS iot_projects (
    project_id    VARCHAR(64) PRIMARY KEY,
    tenant_id     VARCHAR(64) NOT NULL REFERENCES iot_tenants(tenant_id),
    name          VARCHAR(100) NOT NULL,
    description   TEXT,
    created_at    TIMESTAMPTZ  DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_projects_tenant ON iot_projects (tenant_id);

-- 3. 产品表（云端统一标准物模型）
CREATE TABLE IF NOT EXISTS iot_products (
    product_key   VARCHAR(64) PRIMARY KEY,
    tenant_id     VARCHAR(64) NOT NULL REFERENCES iot_tenants(tenant_id),
    name          VARCHAR(100) NOT NULL,
    node_type     VARCHAR(20)  NOT NULL DEFAULT 'DIRECT',   -- DIRECT / GATEWAY / SUB_DEVICE
    thing_model   JSONB        NOT NULL,
    description   TEXT,
    created_at    TIMESTAMPTZ  DEFAULT NOW(),
    updated_at    TIMESTAMPTZ  DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_products_tenant ON iot_products (tenant_id);

-- 4. 通用设备表（含网关-子设备父子关系与设备影子）
CREATE TABLE IF NOT EXISTS iot_devices (
    device_id        VARCHAR(128) PRIMARY KEY,
    tenant_id        VARCHAR(64)  NOT NULL REFERENCES iot_tenants(tenant_id),
    project_id       VARCHAR(64)  NOT NULL REFERENCES iot_projects(project_id),
    product_key      VARCHAR(64)  NOT NULL REFERENCES iot_products(product_key),
    device_key       VARCHAR(64)  NOT NULL,
    parent_device_id VARCHAR(128) REFERENCES iot_devices(device_id),
    name             VARCHAR(100),
    device_secret    VARCHAR(128) NOT NULL,
    enabled          BOOLEAN      NOT NULL DEFAULT TRUE,
    online_status    BOOLEAN      NOT NULL DEFAULT FALSE,
    last_seen_at     TIMESTAMPTZ,
    shadow_reported  JSONB        NOT NULL DEFAULT '{}'::jsonb,
    shadow_desired   JSONB        NOT NULL DEFAULT '{}'::jsonb,
    tags             JSONB        NOT NULL DEFAULT '{}'::jsonb,
    created_at       TIMESTAMPTZ  DEFAULT NOW(),
    updated_at       TIMESTAMPTZ  DEFAULT NOW(),
    UNIQUE (product_key, device_key)
);
CREATE INDEX IF NOT EXISTS idx_devices_tenant_project ON iot_devices (tenant_id, project_id);
CREATE INDEX IF NOT EXISTS idx_devices_parent ON iot_devices (parent_device_id);

-- 5. 平台通用属性时序超表 (TimescaleDB)
CREATE TABLE IF NOT EXISTS iot_property_logs (
    ts            TIMESTAMPTZ NOT NULL,
    tenant_id     VARCHAR(64) NOT NULL,
    project_id    VARCHAR(64) NOT NULL,
    product_key   VARCHAR(64) NOT NULL,
    device_key    VARCHAR(64) NOT NULL,
    property_id   VARCHAR(64) NOT NULL,
    value_num     DOUBLE PRECISION,
    value_text    TEXT,
    value_json    JSONB
);
SELECT create_hypertable('iot_property_logs', 'ts', if_not_exists => TRUE);
CREATE INDEX IF NOT EXISTS idx_prop_logs_lookup
    ON iot_property_logs (tenant_id, product_key, device_key, property_id, ts DESC);

-- 6. 平台通用事件超表 (TimescaleDB)
CREATE TABLE IF NOT EXISTS iot_event_logs (
    ts            TIMESTAMPTZ NOT NULL,
    tenant_id     VARCHAR(64) NOT NULL,
    project_id    VARCHAR(64) NOT NULL,
    product_key   VARCHAR(64) NOT NULL,
    device_key    VARCHAR(64) NOT NULL,
    event_id      VARCHAR(64) NOT NULL,
    event_level   VARCHAR(16) NOT NULL DEFAULT 'INFO',
    payload       JSONB       NOT NULL,
    raw_payload   JSONB
);
SELECT create_hypertable('iot_event_logs', 'ts', if_not_exists => TRUE);
CREATE INDEX IF NOT EXISTS idx_event_logs_lookup
    ON iot_event_logs (tenant_id, project_id, event_id, ts DESC);

-- 7. 平台通用服务/指令下发审计表
CREATE TABLE IF NOT EXISTS iot_service_logs (
    req_id        VARCHAR(64) PRIMARY KEY,
    tenant_id     VARCHAR(64) NOT NULL,
    project_id    VARCHAR(64) NOT NULL,
    product_key   VARCHAR(64) NOT NULL,
    device_key    VARCHAR(64) NOT NULL,
    service_id    VARCHAR(64) NOT NULL,
    input_params  JSONB,
    output_result JSONB,
    status        VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    latency_ms    INTEGER,
    created_at    TIMESTAMPTZ DEFAULT NOW(),
    replied_at    TIMESTAMPTZ
);
CREATE INDEX IF NOT EXISTS idx_service_logs_device
    ON iot_service_logs (tenant_id, product_key, device_key, created_at DESC);

-- 8. 平台通用数据转发规则表
CREATE TABLE IF NOT EXISTS iot_forward_rules (
    rule_id        VARCHAR(64) PRIMARY KEY,
    tenant_id      VARCHAR(64) NOT NULL REFERENCES iot_tenants(tenant_id),
    project_id     VARCHAR(64),
    name           VARCHAR(100) NOT NULL,
    product_key    VARCHAR(64)  NOT NULL DEFAULT '*',
    message_type   VARCHAR(16)  NOT NULL DEFAULT '*',
    event_id       VARCHAR(64)  NOT NULL DEFAULT '*',
    target_type    VARCHAR(20)  NOT NULL,
    target_config  JSONB        NOT NULL,
    enabled        BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at     TIMESTAMPTZ  DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_forward_rules_tenant ON iot_forward_rules (tenant_id, enabled);
