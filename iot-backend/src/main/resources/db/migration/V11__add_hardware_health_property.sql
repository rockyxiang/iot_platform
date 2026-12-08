-- =====================================================================
-- V11: 为 esp32_rid_detector 物模型新增硬件健康状态属性 hardware_health
-- =====================================================================

UPDATE iot_products
SET thing_model = jsonb_set(
        thing_model,
        '{properties}',
        COALESCE(thing_model->'properties', '[]'::jsonb) || '[
          {
            "identifier": "hardware_health",
            "name": "硬件健康状态",
            "dataType": "struct",
            "accessMode": "r",
            "specs": [
              {"identifier": "status", "name": "总体健康状态", "dataType": "enum", "enumValues": ["normal", "degraded", "fault"]},
              {"identifier": "gps", "name": "GPS模块状态", "dataType": "enum", "enumValues": ["ok", "fault"]},
              {"identifier": "cellular", "name": "4G模组状态", "dataType": "enum", "enumValues": ["ok", "fault"]},
              {"identifier": "wifi_sniffer", "name": "Wi-Fi监听模块状态", "dataType": "enum", "enumValues": ["ok", "fault"]},
              {"identifier": "ble_sniffer", "name": "BLE监听模块状态", "dataType": "enum", "enumValues": ["ok", "fault"]}
            ]
          }
        ]'::jsonb
    ),
    updated_at = NOW()
WHERE product_key = 'esp32_rid_detector'
  AND NOT EXISTS (
      SELECT 1
      FROM jsonb_array_elements(COALESCE(thing_model->'properties', '[]'::jsonb)) AS prop
      WHERE prop->>'identifier' = 'hardware_health'
  );

-- 同步刷新当前生效版本快照，保持与产品物模型一致
UPDATE iot_product_tsl_versions v
SET thing_model = p.thing_model
FROM iot_products p
WHERE v.product_key = p.product_key
  AND v.tenant_id = p.tenant_id
  AND v.product_key = 'esp32_rid_detector'
  AND v.is_current = TRUE;
