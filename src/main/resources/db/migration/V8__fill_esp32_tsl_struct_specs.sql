-- =====================================================================
-- V8: 补全 esp32_rid_detector 物模型中缺失的 struct 子字段 specs
--     1. 属性 cellular_status
--     2. 服务 get_info 出参 push / cellular
-- =====================================================================

UPDATE iot_products
SET thing_model = jsonb_set(
        jsonb_set(
            thing_model,
            '{properties}',
            COALESCE(
                (
                    SELECT jsonb_agg(
                        CASE
                            WHEN prop->>'identifier' = 'cellular_status'
                                 AND (prop->'specs' IS NULL OR jsonb_array_length(prop->'specs') = 0)
                            THEN prop || jsonb_build_object(
                                'specs',
                                '[
                                  {"identifier": "imei", "name": "4G模组IMEI", "dataType": "string"},
                                  {"identifier": "csq", "name": "信号强度(CSQ)", "dataType": "int", "min": 0, "max": 31},
                                  {"identifier": "online", "name": "4G联网状态", "dataType": "bool"}
                                ]'::jsonb
                            )
                            ELSE prop
                        END
                    )
                    FROM jsonb_array_elements(COALESCE(thing_model->'properties', '[]'::jsonb)) AS prop
                ),
                '[]'::jsonb
            )
        ),
        '{services}',
        COALESCE(
            (
                SELECT jsonb_agg(
                    CASE
                        WHEN svc->>'identifier' = 'get_info'
                        THEN jsonb_set(
                            svc,
                            '{outputs}',
                            COALESCE(
                                (
                                    SELECT jsonb_agg(
                                        CASE
                                            WHEN outp->>'identifier' = 'push'
                                                 AND (outp->'specs' IS NULL OR jsonb_array_length(outp->'specs') = 0)
                                            THEN outp || jsonb_build_object(
                                                'specs',
                                                '[
                                                  {"identifier": "enable", "name": "推送开关", "dataType": "bool"},
                                                  {"identifier": "host", "name": "目标主机", "dataType": "string"},
                                                  {"identifier": "port", "name": "目标端口", "dataType": "int", "min": 1, "max": 65535},
                                                  {"identifier": "connected", "name": "当前连接状态", "dataType": "bool"},
                                                  {"identifier": "tx_count", "name": "累计推送条数", "dataType": "long", "min": 0}
                                                ]'::jsonb
                                            )
                                            WHEN outp->>'identifier' = 'cellular'
                                                 AND (outp->'specs' IS NULL OR jsonb_array_length(outp->'specs') = 0)
                                            THEN outp || jsonb_build_object(
                                                'specs',
                                                '[
                                                  {"identifier": "ready", "name": "模组就绪状态", "dataType": "bool"},
                                                  {"identifier": "imei", "name": "4G模组IMEI", "dataType": "string"},
                                                  {"identifier": "csq", "name": "信号强度(CSQ)", "dataType": "int", "min": 0, "max": 31}
                                                ]'::jsonb
                                            )
                                            ELSE outp
                                        END
                                    )
                                    FROM jsonb_array_elements(COALESCE(svc->'outputs', '[]'::jsonb)) AS outp
                                ),
                                '[]'::jsonb
                            )
                        )
                        ELSE svc
                    END
                )
                FROM jsonb_array_elements(COALESCE(thing_model->'services', '[]'::jsonb)) AS svc
            ),
            '[]'::jsonb
        )
    ),
    updated_at = NOW()
WHERE product_key = 'esp32_rid_detector';
