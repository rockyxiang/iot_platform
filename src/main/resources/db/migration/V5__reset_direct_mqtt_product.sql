-- =====================================================================
-- V5: 重置产品与设备演示数据，聚焦单一 MQTT 直连产品 (esp32_rid_detector)
-- =====================================================================

-- 1. 解除侦测站设备的网关挂载关系，改为 MQTT 直连并分配独立密钥
UPDATE iot_devices
SET parent_device_id = NULL,
    device_secret = CASE device_key
        WHEN '866123456789012' THEN 'esp32_secret_001'
        WHEN '864804079386173' THEN 'esp32_secret_002'
        ELSE device_secret
    END,
    updated_at = NOW()
WHERE product_key = 'esp32_rid_detector';

-- 2. 清理不再使用的边缘网关设备与网关产品
DELETE FROM iot_devices WHERE product_key = 'edge_gateway_box';
DELETE FROM iot_products WHERE product_key = 'edge_gateway_box';

-- 3. 将唯一产品 esp32_rid_detector 调整为 MQTT 直连设备 (DIRECT)
UPDATE iot_products
SET node_type = 'DIRECT',
    name = 'ESP32-S3/C3 无人机 RID 侦测站',
    description = '支持 GB 46750-2025 与 GB 42590-2023 的 Wi-Fi/BLE RID 监听及 GPS 侦测终端（MQTT 直连）',
    updated_at = NOW()
WHERE product_key = 'esp32_rid_detector';
