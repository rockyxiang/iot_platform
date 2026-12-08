-- =====================================================================
-- V3: 演示初始化数据（默认租户 / 项目空间 / 边缘网关与 ESP32 侦测站产品 / 示例成员与规则）
-- =====================================================================

INSERT INTO iot_tenants (tenant_id, name)
VALUES ('tenant_demo', '默认演示租户')
ON CONFLICT (tenant_id) DO NOTHING;

INSERT INTO iot_projects (project_id, tenant_id, name, description)
VALUES ('proj_low_altitude', 'tenant_demo', '低空安防示范区', '云边协同无人机 RID 侦测项目空间')
ON CONFLICT (project_id) DO NOTHING;

INSERT INTO iot_products (product_key, tenant_id, name, node_type, thing_model, description)
VALUES (
    'edge_gateway_box',
    'tenant_demo',
    '现场边缘计算网关',
    'GATEWAY',
    '{
      "version": "1.0",
      "properties": [
        {"identifier": "cpu_usage", "name": "CPU使用率", "dataType": "double", "accessMode": "r", "unit": "%"},
        {"identifier": "sub_device_count", "name": "在线子设备数", "dataType": "int", "accessMode": "r"}
      ],
      "events": [
        {"identifier": "device_offline", "name": "网关离线", "level": "WARN"}
      ],
      "services": []
    }'::jsonb,
    '负责南向协议编解码与北向标准物模型代理上云'
)
ON CONFLICT (product_key) DO NOTHING;

INSERT INTO iot_products (product_key, tenant_id, name, node_type, thing_model, description)
VALUES (
    'esp32_rid_detector',
    'tenant_demo',
    'ESP32-S3/C3 无人机 RID 侦测站',
    'SUB_DEVICE',
    '{
      "version": "1.0",
      "properties": [
        {
          "identifier": "gps",
          "name": "设备自身GPS定位",
          "dataType": "struct",
          "accessMode": "r",
          "specs": [
            {"identifier": "detector_sn", "name": "设备序列号(4G IMEI)", "dataType": "string"},
            {"identifier": "lat", "name": "纬度", "dataType": "double", "min": -90, "max": 90, "unit": "°"},
            {"identifier": "lon", "name": "经度", "dataType": "double", "min": -180, "max": 180, "unit": "°"},
            {"identifier": "alt_m", "name": "海拔高度", "dataType": "double", "unit": "m"},
            {"identifier": "geoid_m", "name": "大地水准面差距", "dataType": "double", "unit": "m"},
            {"identifier": "speed_kmh", "name": "对地速度", "dataType": "double", "min": 0, "unit": "km/h"},
            {"identifier": "course_deg", "name": "真北航向", "dataType": "double", "min": 0, "max": 360, "unit": "°"},
            {"identifier": "fixq", "name": "定位质量标志", "dataType": "int", "min": 0, "max": 9},
            {"identifier": "sats", "name": "参与定位卫星数", "dataType": "int", "min": 0, "max": 64},
            {"identifier": "hdop", "name": "水平精度因子", "dataType": "double", "min": 0},
            {"identifier": "gps_utc_time", "name": "UTC定位时间(ISO-8601)", "dataType": "string"}
          ]
        },
        {"identifier": "gps_interval_ms", "name": "GPS发送周期", "dataType": "int", "accessMode": "rw", "min": 100, "max": 600000, "unit": "ms"},
        {"identifier": "ip_mode", "name": "网络地址模式", "dataType": "enum", "accessMode": "rw", "enumValues": ["dhcp", "static"]},
        {"identifier": "local_ip", "name": "本机实际IP", "dataType": "string", "accessMode": "r"},
        {"identifier": "local_data_port", "name": "本地数据监听端口", "dataType": "int", "accessMode": "rw", "min": 1, "max": 65535},
        {"identifier": "mac_address", "name": "网口MAC地址", "dataType": "string", "accessMode": "r"},
        {"identifier": "push_enable", "name": "主动推送开关", "dataType": "bool", "accessMode": "rw"},
        {"identifier": "push_target", "name": "主动推送目标与统计", "dataType": "struct", "accessMode": "r"},
        {"identifier": "cellular_status", "name": "4G模组状态", "dataType": "struct", "accessMode": "r"}
      ],
      "events": [
        {"identifier": "rid_detected", "name": "无人机RID侦测事件", "level": "INFO"},
        {"identifier": "rid_abnormal_status", "name": "无人机异常运行状态告警", "level": "ERROR"},
        {"identifier": "device_offline", "name": "设备离线事件", "level": "WARN"}
      ],
      "services": [
        {"identifier": "get_info", "name": "查询设备、网络和推送状态", "inputs": []},
        {"identifier": "set_gps", "name": "修改GPS JSON发送间隔", "inputs": [
          {"identifier": "interval_ms", "dataType": "int", "required": true, "min": 100, "max": 600000}
        ]},
        {"identifier": "set_local", "name": "修改本机静态IP或数据监听端口", "inputs": [
          {"identifier": "ip", "dataType": "string", "required": false},
          {"identifier": "port", "dataType": "int", "required": false, "min": 1, "max": 65535}
        ]},
        {"identifier": "set_ip_mode", "name": "切换静态IP/DHCP", "inputs": [
          {"identifier": "mode", "dataType": "enum", "required": true, "enumValues": ["dhcp", "static"]},
          {"identifier": "ip", "dataType": "string", "required": false},
          {"identifier": "netmask", "dataType": "string", "required": false},
          {"identifier": "gw", "dataType": "string", "required": false}
        ]},
        {"identifier": "set_push", "name": "配置主动推送目标与开关", "inputs": [
          {"identifier": "host", "dataType": "string", "required": false},
          {"identifier": "port", "dataType": "int", "required": false, "min": 1, "max": 65535},
          {"identifier": "enable", "dataType": "bool", "required": false}
        ]},
        {"identifier": "set_sources", "name": "选择主动推送的数据来源", "inputs": [
          {"identifier": "sources", "dataType": "array", "required": true}
        ]},
        {"identifier": "set_proto", "name": "选择推送协议插件", "inputs": [
          {"identifier": "proto", "dataType": "enum", "required": true, "enumValues": ["raw_tcp", "mqtt"]}
        ]},
        {"identifier": "set_mac", "name": "设置网口MAC或恢复出厂MAC", "inputs": [
          {"identifier": "mac", "dataType": "string", "required": false},
          {"identifier": "factory", "dataType": "bool", "required": false}
        ]}
      ]
    }'::jsonb,
    '支持 GB 46750-2025 与 GB 42590-2023 的 Wi-Fi/BLE RID 监听及 GPS 侦测终端'
)
ON CONFLICT (product_key) DO NOTHING;

INSERT INTO iot_devices (device_id, tenant_id, project_id, product_key, device_key, name, device_secret, tags)
VALUES (
    'edge_gateway_box:gw-site-01', 'tenant_demo', 'proj_low_altitude',
    'edge_gateway_box', 'gw-site-01', '东区边缘计算盒子-01', 'gw_secret_123', '{"site":"east-zone"}'::jsonb
)
ON CONFLICT (device_id) DO NOTHING;

INSERT INTO iot_devices (device_id, tenant_id, project_id, product_key, device_key, parent_device_id, name, device_secret, tags)
VALUES
    ('esp32_rid_detector:866123456789012', 'tenant_demo', 'proj_low_altitude', 'esp32_rid_detector', '866123456789012', 'edge_gateway_box:gw-site-01', '侦测站-东区1号', 'sub_placeholder_1', '{"deploy_type":"FIXED"}'::jsonb),
    ('esp32_rid_detector:864804079386173', 'tenant_demo', 'proj_low_altitude', 'esp32_rid_detector', '864804079386173', 'edge_gateway_box:gw-site-01', '侦测站-西区2号', 'sub_placeholder_2', '{"deploy_type":"MOBILE"}'::jsonb)
ON CONFLICT (device_id) DO NOTHING;

INSERT INTO iot_forward_rules (rule_id, tenant_id, project_id, name, product_key, message_type, event_id, target_type, target_config, enabled)
VALUES (
    'rule_demo_stream',
    'tenant_demo',
    'proj_low_altitude',
    '默认事件流转至Redis Stream',
    '*',
    'EVENT',
    '*',
    'REDIS_STREAM',
    '{"stream_key":"iot:stream:tenant_demo:proj_low_altitude"}'::jsonb,
    TRUE
)
ON CONFLICT (rule_id) DO NOTHING;

INSERT INTO iot_users (user_id, tenant_id, name, account, role_key, project_scope, enabled)
VALUES
    ('u_01', 'tenant_demo', '陈管理员', 'admin@demo.io', 'tenant_admin', '*', TRUE),
    ('u_02', 'tenant_demo', '李运维', 'ops@demo.io', 'ops_engineer', 'proj_low_altitude', TRUE),
    ('u_03', 'tenant_demo', '王观察员', 'viewer@demo.io', 'viewer', 'proj_low_altitude', TRUE)
ON CONFLICT (user_id) DO NOTHING;
