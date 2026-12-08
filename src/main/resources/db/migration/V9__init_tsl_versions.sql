-- =====================================================================
-- V9: 新增物模型版本快照表，支持物模型版本发布、历史查看与一键回滚
-- =====================================================================

CREATE TABLE IF NOT EXISTS iot_product_tsl_versions (
    version_id    BIGSERIAL PRIMARY KEY,
    tenant_id     VARCHAR(64) NOT NULL,
    product_key   VARCHAR(64) NOT NULL,
    version       VARCHAR(32) NOT NULL,
    thing_model   JSONB       NOT NULL,
    release_notes TEXT        NOT NULL DEFAULT '',
    published_by  VARCHAR(64) NOT NULL DEFAULT 'system',
    is_current    BOOLEAN     NOT NULL DEFAULT FALSE,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uk_product_tsl_version UNIQUE (tenant_id, product_key, version),
    CONSTRAINT fk_tsl_version_product FOREIGN KEY (product_key) REFERENCES iot_products (product_key) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_product_tsl_versions_lookup
    ON iot_product_tsl_versions (tenant_id, product_key, created_at DESC);

-- 将已有产品当前物模型回填为初始版本快照
INSERT INTO iot_product_tsl_versions (
    tenant_id, product_key, version, thing_model, release_notes, published_by, is_current
)
SELECT
    tenant_id,
    product_key,
    COALESCE(NULLIF(BTRIM(thing_model->>'version'), ''), '1.0') AS version,
    thing_model,
    '初始物模型版本',
    'system',
    TRUE
FROM iot_products
ON CONFLICT (tenant_id, product_key, version) DO NOTHING;
