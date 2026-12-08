-- =====================================================================
-- V10: 物模型历史版本增加 status 字段（ACTIVE / DEPRECATED），支持停用老版本禁止误回滚
-- =====================================================================

ALTER TABLE iot_product_tsl_versions
    ADD COLUMN IF NOT EXISTS status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE';
