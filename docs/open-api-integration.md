# IoT 平台开放接入文档（面向下游业务系统）

> 适用对象：低空安防等上层业务系统对接 `iot-platform`  
> 服务默认地址：REST `http://{host}:8080/api/v1` · Redis `{host}:6379` (DB 0)

---

## 0. 认证方式（机对机 M2M）

业务系统调用所有 `/api/v1/**` 接口时，在 HTTP Header 携带应用级 API Key：

| Header | 必填 | 说明 | 示例 |
| :--- | :---: | :--- | :--- |
| `X-Api-Key` | 是 | 应用级密钥（内置演示值：`ak_low_altitude_demo_2026`，对应租户 `tenant_demo`、角色 `ops_engineer`） | `ak_low_altitude_demo_2026` |
| `X-Project-Id` | 否 | 项目空间隔离 ID（传了则按该项目过滤，不传则查租户下全部项目） | `proj_low_altitude` |
| `Content-Type` | 是 | JSON 请求体 | `application/json` |

**通用错误返回格式**：
```json
{ "ok": false, "err": "具体错误说明" }
```
- `401`：未提供或无效的 `X-Api-Key`
- `403`：该 API Key 绑定角色缺少所需权限点（`device:write` / `device:invoke` 等）
- `400`：参数缺失、TSL 校验不通过或业务规则拦截
- `404`：设备或资源不存在
- `504`：远程服务下发超时（设备 5s 内未回执）

---

## 1. 第一类：设备管理与控制 REST 接口

### 1.1 分页查询设备列表
- **接口**：`GET /api/v1/devices`
- **Query 参数**：
  - `productKey`（可选）：按产品过滤，如 `esp32_rid_detector`
  - `keyword`（可选）：按 `device_key` / `name` 模糊搜索
  - `online`（可选）：`true` / `false`
  - `page`（默认 `1`）、`pageSize`（默认 `20`）
- **返回示例**：
```json
{
  "items": [
    {
      "device_id": "esp32_rid_detector:866123456789012",
      "tenant_id": "tenant_demo",
      "project_id": "proj_low_altitude",
      "product_key": "esp32_rid_detector",
      "device_key": "866123456789012",
      "parent_device_id": null,
      "name": "1号侦测站",
      "enabled": true,
      "online_status": true,
      "last_seen_at": "2026-12-01T16:04:16.708Z",
      "shadow_reported": {
        "gps": { "lat": 22.7499338, "lon": 113.8866923, "alt_m": 86.0, "fixq": 1, "sats": 12, "gps_utc_time_ms": 1796141056696 },
        "firmware_version": "1.2.0",
        "hardware_health": { "status": "normal", "gps": "ok", "cellular": "ok", "wifi_sniffer": "ok", "ble_sniffer": "ok" }
      },
      "tags": {}
    }
  ],
  "total": 2,
  "page": 1,
  "page_size": 20
}
```

### 1.2 查询单台设备详情与影子（兜底接口）
- **接口**：`GET /api/v1/devices/{productKey}/{deviceKey}/shadow`
- **返回**：单条 `DeviceSummary` 对象（结构同上 `items[0]`，包含完整持久化的 `shadow_reported`、`online_status`、`last_seen_at`）。

### 1.3 注册单台设备
- **接口**：`POST /api/v1/devices`（需权限 `device:write`）
- **请求体**：
```json
{
  "product_key": "esp32_rid_detector",
  "device_key": "866123456789099",
  "project_id": "proj_low_altitude",
  "name": "2号侦测站",
  "device_secret": "可选，不传则自动生成"
}
```
- **返回**：
```json
{
  "ok": true,
  "device_id": "esp32_rid_detector:866123456789099",
  "parent_device_id": "",
  "mqtt_username": "esp32_rid_detector&866123456789099",
  "mqtt_client_id": "esp32_rid_detector:866123456789099"
}
```

### 1.4 批量注册设备
- **接口**：`POST /api/v1/devices/batch`（需权限 `device:write`，单批最多 500 台）
- **请求体**：
```json
{
  "product_key": "esp32_rid_detector",
  "project_id": "proj_low_altitude",
  "devices": [
    { "device_key": "866001", "name": "站点A", "device_secret": "sec_a" },
    { "device_key": "866002", "name": "站点B" }
  ]
}
```
- **返回**：`{ "ok": true, "total": 2, "success_count": 2, "failed_count": 0, "created": [...], "errors": [...] }`

### 1.5 编辑 / 启停设备 & 删除设备
- **编辑 / 禁用**：`PUT /api/v1/devices/{productKey}/{deviceKey}`（需 `device:write`）
  ```json
  { "project_id": "proj_low_altitude", "name": "新名称", "enabled": false }
  ```
- **删除**：`DELETE /api/v1/devices/{productKey}/{deviceKey}`（需 `device:write`）

### 1.6 同步下发服务指令（远程控制 / OTA 通知）
- **接口**：`POST /api/v1/products/{productKey}/devices/{deviceKey}/services/{serviceId}`（需 `device:invoke`）
- **说明**：平台按产品 TSL 自动校验入参类型、必填项、范围与枚举值，经 MQTT 下发并同步等待设备回执（默认超时 5s），同时记录到 `iot_service_logs`。
- **请求体示例（`serviceId = set_gps`）**：
  ```json
  { "interval_ms": 10000 }
  ```
- **请求体示例（`serviceId = ota_notify`）**：
  ```json
  {
    "task_id": "ota_20261203_001",
    "version": "1.3.0",
    "download_url": "https://ota.example.com/fw/v1.3.0.bin",
    "sha256": "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
  }
  ```
- **返回示例**：
  ```json
  {
    "timestamp": "2026-12-01T15:59:19.227Z",
    "reqId": "req-f78ff4ddc71b",
    "serviceId": "set_gps",
    "ok": true,
    "data": { "req_id": "req-f78ff4ddc71b", "ok": true, "interval_ms": 10000 },
    "errorMessage": null
  }
  ```

### 1.7 历史事件与指令审计查询（辅助）
- **最近事件**：`GET /api/v1/events?eventId=rid_detected&level=INFO&limit=50`
- **指令日志**：`GET /api/v1/service-logs?productKey=esp32_rid_detector&deviceKey=866123456789012&limit=50`

---

## 2. 第二类：Redis 设备影子结构

设备每次上报属性（`thing/property/post`）后，IoT 平台会先在 PostgreSQL 中增量合并 `shadow_reported`，再将**合并后的完整影子 JSON** 写入 Redis。

- **Key 格式**：
  ```text
  iot:shadow:{tenantId}:{productKey}:{deviceKey}
  ```
  示例：`iot:shadow:tenant_demo:esp32_rid_detector:866123456789012`
- **Redis 类型**：`STRING`（JSON 字符串）
- **TTL（过期时间）**：**10 分钟（600 秒）**，每次属性上报自动刷新 TTL。
- **Value 结构示例**（对应产品 TSL `properties` 的合并快照）：
```json
{
  "gps": {
    "detector_sn": "866123456789012",
    "lat": 22.7499338,
    "lon": 113.8866923,
    "alt_m": 86.0,
    "geoid_m": -3.1,
    "speed_kmh": 0.249,
    "course_deg": 120.0,
    "fixq": 1,
    "sats": 12,
    "hdop": 0.95,
    "gps_utc_time_ms": 1796141056696
  },
  "firmware_version": "1.2.0",
  "hardware_version": "ESP32-S3-V2",
  "gps_interval_ms": 60000,
  "ip_mode": "dhcp",
  "local_ip": "192.168.1.20",
  "local_data_port": 8888,
  "mac_address": "02:11:22:33:44:55",
  "cellular_status": {
    "imei": "866123456789012",
    "csq": 24,
    "online": true
  },
  "hardware_health": {
    "status": "normal",
    "gps": "ok",
    "cellular": "ok",
    "wifi_sniffer": "ok",
    "ble_sniffer": "ok"
  },
  "uptime_s": 3600
}
```

> **业务系统读取建议（缓存穿透兜底）**：
> 1. 优先 `GET iot:shadow:{tenantId}:{productKey}:{deviceKey}`；
> 2. 若返回 `nil`（设备离线超过 10 分钟导致缓存过期），降级调用 REST 接口 `GET /api/v1/devices/{productKey}/{deviceKey}/shadow` 从数据库读取最后一次持久化影子与 `online_status`。

---

## 3. 第三类：事件发布结构（Redis Stream / Webhook）

IoT 平台通过规则引擎（`iot_forward_rules`）将设备消息实时转发给下游业务系统，支持 **Redis Stream（推荐）** 和 **HTTP Webhook** 两种方式。

### 3.1 Redis Stream 队列结构
- **默认 Stream Key**（可在控制台「规则引擎」自定义）：
  ```text
  iot:stream:{tenantId}:{projectId}
  ```
  演示环境默认：`iot:stream:tenant_demo:proj_low_altitude`
- **每条 Stream Entry 的 4 个顶层 Field**：

| Field | 类型 | 说明 | 示例 |
| :--- | :---: | :--- | :--- |
| `type` | `string` | 消息大类：`EVENT` / `PROPERTY` / `STATUS` | `EVENT` |
| `product_key` | `string` | 产品标识 | `esp32_rid_detector` |
| `device_key` | `string` | 设备标识 | `866123456789012` |
| `payload` | `string` | 完整信封 JSON 字符串（结构见下节） | `{"tenant_id":...}` |

### 3.2 `payload` 完整信封 JSON 结构（Webhook 直接 POST 此 JSON）

#### (1) 事件类（`type = "EVENT"`）
```json
{
  "tenant_id": "tenant_demo",
  "project_id": "proj_low_altitude",
  "product_key": "esp32_rid_detector",
  "device_key": "866123456789012",
  "type": "EVENT",
  "event_id": "rid_detected",
  "level": "INFO",
  "ts": "2026-12-01T16:04:16.704647340Z",
  "params": {
    "detector_sn": "866123456789012",
    "standard": "GB 46750-2025",
    "source_type": "wifi",
    "channel": 6,
    "channel_desc": "2.4GHz",
    "capture_time_ms": 26,
    "source_mac": "8C:1E:D9:3B:AE:1D",
    "rssi_dbm": -71,
    "protocol_version": "V1.0",
    "serial_number": "1581F8HGX261H00A1CJ1",
    "drone_model": "Matrice 4TD",
    "real_name_registration": null,
    "operation_category": "开放类",
    "drone_class": "轻型",
    "gcs": { "type": "地面控制站", "longitude": 113.8762366, "latitude": 22.7441417, "altitude": 49.5 },
    "drone": {
      "longitude": 113.8775335, "latitude": 22.7364902, "track_angle": 0.0,
      "ground_speed": 10.9, "relative_altitude": 118.0, "vertical_speed": 0.0,
      "altitude": 168.0, "barometric_altitude": 124.0
    },
    "status": {
      "operation_status": "空中", "coordinate_system": "WGS-84",
      "horizontal_accuracy": 12, "vertical_accuracy": 2, "speed_accuracy": 4
    },
    "timestamp_ms": 1796141056696,
    "timestamp_accuracy": 1
  }
}
```

其他常见 `event_id` 的 `params` 示例：
- **`device_fault`**（`level: "ERROR"`）：`{"module": "gps", "code": "GPS_ANTENNA_OPEN", "message": "GPS天线开路"}`
- **`ota_progress`**（`level: "INFO" | "ERROR"`）：`{"task_id": "ota_001", "target_version": "1.3.0", "stage": "downloading", "progress": 60, "err_msg": ""}`

#### (2) 上下线状态类（`type = "STATUS"`，需在规则引擎启用 `STATUS` 或 `*` 规则）
```json
{
  "tenant_id": "tenant_demo",
  "project_id": "proj_low_altitude",
  "product_key": "esp32_rid_detector",
  "device_key": "866123456789012",
  "type": "STATUS",
  "ts": "2026-12-01T16:05:00.123Z",
  "online": false,
  "reason": "vernemq_offline"
}
```

#### (3) 属性上报类（`type = "PROPERTY"`，需在规则引擎启用 `PROPERTY` 或 `*` 规则）
```json
{
  "tenant_id": "tenant_demo",
  "project_id": "proj_low_altitude",
  "product_key": "esp32_rid_detector",
  "device_key": "866123456789012",
  "type": "PROPERTY",
  "ts": "2026-12-01T16:04:16.708Z",
  "params": {
    "gps": { "lat": 22.7499338, "lon": 113.8866923, "alt_m": 86.0, "fixq": 1 }
  }
}
```

### 3.3 业务系统消费 Redis Stream 推荐姿势（Consumer Group）
```bash
# 1. 初始化消费者组（仅启动时执行一次，MKSTREAM 自动建流）
XGROUP CREATE iot:stream:tenant_demo:proj_low_altitude biz_consumer_group 0 MKSTREAM

# 2. 阻塞拉取未消费消息（多实例部署自动负载均衡）
XREADGROUP GROUP biz_consumer_group worker-1 COUNT 50 BLOCK 2000 STREAMS iot:stream:tenant_demo:proj_low_altitude >

# 3. 业务处理完成后 ACK 确认
XACK iot:stream:tenant_demo:proj_low_altitude biz_consumer_group <entry-id>
```
