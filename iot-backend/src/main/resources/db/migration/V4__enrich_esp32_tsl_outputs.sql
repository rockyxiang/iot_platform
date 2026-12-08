-- =====================================================================
-- V4: 完善 ESP32 RID 侦测站物模型（补充 gps_utc_time_ms、事件 outputs 与服务 outputs）
-- =====================================================================

UPDATE iot_products
SET thing_model = '{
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
        {"identifier": "gps_utc_time_ms", "name": "UTC定位时间戳", "dataType": "long", "min": 0, "unit": "ms"}
      ]
    },
    {"identifier": "firmware_version", "name": "当前固件版本", "dataType": "string", "accessMode": "r"},
    {"identifier": "hardware_version", "name": "硬件版本", "dataType": "string", "accessMode": "r"},
    {"identifier": "gps_interval_ms", "name": "GPS发送周期", "dataType": "int", "accessMode": "rw", "min": 100, "max": 600000, "unit": "ms"},
    {"identifier": "ip_mode", "name": "网络地址模式", "dataType": "enum", "accessMode": "rw", "enumValues": ["dhcp", "static"]},
    {"identifier": "local_ip", "name": "本机实际IP", "dataType": "string", "accessMode": "r"},
    {"identifier": "local_data_port", "name": "本地数据监听端口", "dataType": "int", "accessMode": "rw", "min": 1, "max": 65535},
    {"identifier": "mac_address", "name": "网口MAC地址", "dataType": "string", "accessMode": "r"},
    {"identifier": "cellular_status", "name": "4G模组状态", "dataType": "struct", "accessMode": "r"},
    {"identifier": "uptime_s", "name": "设备运行时长", "dataType": "int", "accessMode": "r", "min": 0, "unit": "s"}
  ],
  "events": [
    {
      "identifier": "rid_detected",
      "name": "无人机RID侦测事件",
      "level": "INFO",
      "outputs": [
        {"identifier": "detector_sn", "name": "接收站4G IMEI", "dataType": "string"},
        {"identifier": "standard", "name": "协议标准", "dataType": "enum", "enumValues": ["GB 46750-2025", "GB 42590-2023"]},
        {"identifier": "source_type", "name": "无线承载", "dataType": "enum", "enumValues": ["wifi", "ble"]},
        {"identifier": "channel", "name": "接收信道", "dataType": "int", "min": 0},
        {"identifier": "channel_desc", "name": "信道描述", "dataType": "string"},
        {"identifier": "capture_time_ms", "name": "设备运行毫秒(millis)", "dataType": "long", "min": 0, "unit": "ms"},
        {"identifier": "source_mac", "name": "广播源MAC", "dataType": "string"},
        {"identifier": "rssi_dbm", "name": "接收信号强度", "dataType": "int", "unit": "dBm"},
        {"identifier": "protocol_version", "name": "协议版本", "dataType": "string"},
        {"identifier": "serial_number", "name": "无人机序列号", "dataType": "string"},
        {"identifier": "drone_model", "name": "无人机机型", "dataType": "string"},
        {"identifier": "real_name_registration", "name": "实名登记标识", "dataType": "string"},
        {"identifier": "operation_category", "name": "运行分类", "dataType": "string"},
        {"identifier": "drone_class", "name": "无人机分类(按standard解读)", "dataType": "string"},
        {"identifier": "operator_id", "name": "操作员ID(旧国标)", "dataType": "string"},
        {"identifier": "timestamp_ms", "name": "RID载荷时间戳", "dataType": "long", "unit": "ms"},
        {"identifier": "timestamp_accuracy", "name": "时间精度等级码", "dataType": "int"},
        {
          "identifier": "gcs",
          "name": "地面控制站/起飞点",
          "dataType": "struct",
          "specs": [
            {"identifier": "type", "name": "位置类型", "dataType": "string"},
            {"identifier": "longitude", "name": "经度", "dataType": "double", "min": -180, "max": 180, "unit": "°"},
            {"identifier": "latitude", "name": "纬度", "dataType": "double", "min": -90, "max": 90, "unit": "°"},
            {"identifier": "altitude", "name": "大地高", "dataType": "double", "unit": "m"}
          ]
        },
        {
          "identifier": "drone",
          "name": "无人机位置与姿态",
          "dataType": "struct",
          "specs": [
            {"identifier": "longitude", "name": "经度", "dataType": "double", "min": -180, "max": 180, "unit": "°"},
            {"identifier": "latitude", "name": "纬度", "dataType": "double", "min": -90, "max": 90, "unit": "°"},
            {"identifier": "track_angle", "name": "真北航迹角", "dataType": "double", "min": 0, "max": 360, "unit": "°"},
            {"identifier": "ground_speed", "name": "水平地速", "dataType": "double", "min": 0, "unit": "m/s"},
            {"identifier": "relative_altitude", "name": "相对高度", "dataType": "double", "unit": "m"},
            {"identifier": "vertical_speed", "name": "垂直速度", "dataType": "double", "unit": "m/s"},
            {"identifier": "altitude", "name": "大地/几何高度", "dataType": "double", "unit": "m"},
            {"identifier": "barometric_altitude", "name": "气压高度", "dataType": "double", "unit": "m"}
          ]
        },
        {
          "identifier": "status",
          "name": "运行状态与精度",
          "dataType": "struct",
          "specs": [
            {"identifier": "operation_status", "name": "飞行状态", "dataType": "string"},
            {"identifier": "coordinate_system", "name": "坐标参考系", "dataType": "enum", "enumValues": ["WGS-84", "CGCS2000"]},
            {"identifier": "horizontal_accuracy", "name": "水平精度等级码", "dataType": "int"},
            {"identifier": "vertical_accuracy", "name": "垂直精度等级码", "dataType": "int"},
            {"identifier": "speed_accuracy", "name": "速度精度等级码", "dataType": "int"}
          ]
        }
      ]
    },
    {
      "identifier": "ota_progress",
      "name": "固件升级进度与结果",
      "level": "INFO",
      "outputs": [
        {"identifier": "task_id", "name": "升级任务ID", "dataType": "string"},
        {"identifier": "target_version", "name": "目标版本号", "dataType": "string"},
        {"identifier": "stage", "name": "当前阶段", "dataType": "enum", "enumValues": ["downloading", "verifying", "rebooting", "success", "failed"]},
        {"identifier": "progress", "name": "升级进度", "dataType": "int", "min": 0, "max": 100, "unit": "%"},
        {"identifier": "err_msg", "name": "失败原因", "dataType": "string"}
      ]
    },
    {
      "identifier": "device_fault",
      "name": "终端硬件异常事件",
      "level": "ERROR",
      "outputs": [
        {"identifier": "module", "name": "故障模块", "dataType": "enum", "enumValues": ["gps", "4g", "wifi_sniffer", "ble_sniffer", "watchdog"]},
        {"identifier": "code", "name": "错误码", "dataType": "string"},
        {"identifier": "message", "name": "故障描述", "dataType": "string"}
      ]
    }
  ],
  "services": [
    {
      "identifier": "ota_notify",
      "name": "下发固件版本升级通知",
      "inputs": [
        {"identifier": "task_id", "dataType": "string", "required": true},
        {"identifier": "version", "dataType": "string", "required": true},
        {"identifier": "download_url", "dataType": "string", "required": true},
        {"identifier": "sha256", "dataType": "string", "required": true},
        {"identifier": "size_bytes", "dataType": "int", "required": false, "min": 1},
        {"identifier": "force", "dataType": "bool", "required": false},
        {"identifier": "release_notes", "dataType": "string", "required": false}
      ],
      "outputs": [
        {"identifier": "accepted", "name": "是否受理升级", "dataType": "bool"},
        {"identifier": "current_version", "name": "当前固件版本", "dataType": "string"}
      ]
    },
    {
      "identifier": "get_info",
      "name": "查询设备、网络和推送状态",
      "inputs": [],
      "outputs": [
        {"identifier": "sn", "name": "4G IMEI", "dataType": "string"},
        {"identifier": "mac", "name": "网口MAC", "dataType": "string"},
        {"identifier": "firmware_version", "name": "固件版本", "dataType": "string"},
        {"identifier": "ip_mode", "name": "网络模式", "dataType": "enum", "enumValues": ["dhcp", "static"]},
        {"identifier": "local_ip", "name": "本机实际IP", "dataType": "string"},
        {"identifier": "local_data_port", "name": "本地数据端口", "dataType": "int"},
        {"identifier": "gps_interval_ms", "name": "GPS发送周期", "dataType": "int", "unit": "ms"},
        {"identifier": "push", "name": "主动推送状态", "dataType": "struct"},
        {"identifier": "cellular", "name": "4G模组状态", "dataType": "struct"},
        {"identifier": "persisted", "name": "是否已持久化", "dataType": "bool"},
        {"identifier": "pending_apply", "name": "是否存在待生效配置", "dataType": "bool"}
      ]
    },
    {
      "identifier": "set_gps",
      "name": "修改GPS发送间隔",
      "inputs": [
        {"identifier": "interval_ms", "dataType": "int", "required": true, "min": 100, "max": 600000}
      ],
      "outputs": [
        {"identifier": "interval_ms", "name": "生效后的GPS周期", "dataType": "int", "unit": "ms"}
      ]
    },
    {
      "identifier": "set_local",
      "name": "修改本机静态IP或数据监听端口",
      "inputs": [
        {"identifier": "ip", "dataType": "string", "required": false},
        {"identifier": "port", "dataType": "int", "required": false, "min": 1, "max": 65535}
      ],
      "outputs": [
        {"identifier": "ip", "name": "配置IP", "dataType": "string"},
        {"identifier": "port", "name": "配置端口", "dataType": "int"},
        {"identifier": "apply_delay_ms", "name": "延迟生效时间", "dataType": "int", "unit": "ms"}
      ]
    },
    {
      "identifier": "set_ip_mode",
      "name": "切换静态IP/DHCP",
      "inputs": [
        {"identifier": "mode", "dataType": "enum", "required": true, "enumValues": ["dhcp", "static"]},
        {"identifier": "ip", "dataType": "string", "required": false},
        {"identifier": "netmask", "dataType": "string", "required": false},
        {"identifier": "gw", "dataType": "string", "required": false}
      ],
      "outputs": [
        {"identifier": "mode", "name": "目标网络模式", "dataType": "enum", "enumValues": ["dhcp", "static"]},
        {"identifier": "apply_delay_ms", "name": "延迟生效时间", "dataType": "int", "unit": "ms"}
      ]
    },
    {
      "identifier": "set_push",
      "name": "配置主动推送目标与开关",
      "inputs": [
        {"identifier": "host", "dataType": "string", "required": false},
        {"identifier": "port", "dataType": "int", "required": false, "min": 1, "max": 65535},
        {"identifier": "enable", "dataType": "bool", "required": false}
      ],
      "outputs": [
        {"identifier": "host", "name": "推送目标主机", "dataType": "string"},
        {"identifier": "port", "name": "推送目标端口", "dataType": "int"},
        {"identifier": "enable", "name": "推送开关状态", "dataType": "bool"}
      ]
    },
    {
      "identifier": "set_sources",
      "name": "选择主动推送的数据来源",
      "inputs": [
        {"identifier": "sources", "dataType": "array", "required": true}
      ],
      "outputs": [
        {"identifier": "sources", "name": "生效数据源列表", "dataType": "array"},
        {"identifier": "mask", "name": "数据源位掩码", "dataType": "int"}
      ]
    },
    {
      "identifier": "set_proto",
      "name": "选择推送协议插件",
      "inputs": [
        {"identifier": "proto", "dataType": "enum", "required": true, "enumValues": ["raw_tcp", "mqtt"]}
      ],
      "outputs": [
        {"identifier": "proto", "name": "生效协议插件", "dataType": "enum", "enumValues": ["raw_tcp", "mqtt"]}
      ]
    },
    {
      "identifier": "set_mac",
      "name": "设置网口MAC或恢复出厂MAC",
      "inputs": [
        {"identifier": "mac", "dataType": "string", "required": false},
        {"identifier": "factory", "dataType": "bool", "required": false}
      ],
      "outputs": [
        {"identifier": "mac", "name": "生效MAC地址", "dataType": "string"},
        {"identifier": "apply_delay_ms", "name": "延迟生效时间", "dataType": "int", "unit": "ms"}
      ]
    },
    {
      "identifier": "reboot",
      "name": "远程软重启设备",
      "inputs": [
        {"identifier": "delay_ms", "dataType": "int", "required": false, "min": 0, "max": 10000}
      ],
      "outputs": [
        {"identifier": "reboot_in_ms", "name": "倒计时重启时间", "dataType": "int", "unit": "ms"}
      ]
    }
  ]
}'::jsonb
WHERE product_key = 'esp32_rid_detector';
