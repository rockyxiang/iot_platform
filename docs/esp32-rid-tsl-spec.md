# ESP32-S3/C3 无人机 RID 侦测站 · 标准物模型定义文档（TSL v1.0）

> 适用范围：ESP32-S3/C3 侦测终端直连 MQTT（VerneMQ）及 `iot-platform` 标准物模型接入  
> 协议版本：`TSL 1.0` | 产品标识：`esp32_rid_detector` | 节点类型：`DIRECT`（直连 MQTT 设备）

---

## 1. 架构定位与 MQTT Topic 规范

设备认证采用**一机一密**：
- `client_id`：`esp32_rid_detector:{deviceKey}`（建议取设备出厂唯一标识或 4G IMEI）
- `username`：`esp32_rid_detector&{deviceKey}`
- `password`：`device_secret`（平台注册设备时签发）

| 方向 | 能力类型 | MQTT Topic | QoS | 说明 |
| :--- | :--- | :--- | :---: | :--- |
| 设备 → 云端 | **属性上报** | `sys/{productKey}/{deviceKey}/thing/property/post` | 1 | 上报 GPS 定位、固件版本、运行配置等设备自身状态 |
| 设备 → 云端 | **事件上报** | `sys/{productKey}/{deviceKey}/thing/event/{eventId}/post` | 0 / 1 | 上报 RID 侦测记录（QoS 0）、OTA 进度/故障告警（QoS 1） |
| 设备 → 云端 | **在线状态 / LWT** | `sys/{productKey}/{deviceKey}/thing/status` | 1 | 上线发 `{"online":true}`，遗嘱（LWT）发 `{"online":false,"reason":"lwt"}` |
| 云端 → 设备 | **服务下发** | `sys/{productKey}/{deviceKey}/thing/service/{serviceId}/invoke` | 1 | 下发版本升级通知、远程参数配置、重启等指令 |
| 设备 → 云端 | **服务回执** | `sys/{productKey}/{deviceKey}/thing/service/{serviceId}/reply` | 1 | 携带相同 `req_id` 返回执行结果（`ok: true/false`） |

---

## 2. 属性定义（Properties）

属性用于描述**侦测终端自身的状态与配置**，云端会自动写入时序表 `iot_property_logs` 并合并更新设备影子 `shadow_reported`。

### 2.1 核心必选属性：`gps`（结构体 `struct`，只读 `r`）

GPS 是一次定位产生的原子快照，定义为一个 `struct` 复合属性（避免拆散后经纬度错位，并降低时序写入放大）。

| 子字段 (`specs`) | 类型 | 约束 / 单位 | 含义与来源说明 |
| :--- | :---: | :--- | :--- |
| `detector_sn` | `string` | - | 设备序列号（4G 模组 IMEI）；未获取时用 `deviceKey` 兜底 |
| `lat` | `double` | `-90 ~ 90` (`°`) | 纬度，十进制度 7 位小数，南纬为负（RMC/GGA） |
| `lon` | `double` | `-180 ~ 180` (`°`) | 经度，十进制度 7 位小数，西经为负（RMC/GGA） |
| `alt_m` | `double` | `m` | 海拔高度，1 位小数（GGA 第 9 字段） |
| `geoid_m` | `double` | `m` | 大地水准面差距，可为负（GGA 第 11 字段，**非距地高度**） |
| `speed_kmh` | `double` | `>= 0` (`km/h`) | 对地速度，3 位小数（优先 VTG，RMC 兜底） |
| `course_deg` | `double` | `0 ~ 360` (`°`) | 真北航向，1 位小数（优先 VTG，RMC 兜底） |
| `fixq` | `int` | `0 ~ 9` | 定位质量标志（GGA）；**`0` 为无效定位，建议端侧过滤不上报** |
| `sats` | `int` | `0 ~ 64` | 参与定位卫星数（GGA） |
| `hdop` | `double` | `>= 0` | 水平精度因子，2 位小数（GGA） |
| `gps_utc_time_ms` | `long` | `ms`（13 位毫秒） | 由原始 `gps.date` + `gps.time` 合并的 UTC Unix 毫秒时间戳（`int64`），如 `1795424807000` |

**上报 JSON 示例**（Topic：`sys/esp32_rid_detector/866123456789012/thing/property/post`）：
```json
{
  "params": {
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
      "gps_utc_time_ms": 1795424807000
    }
  }
}
```

### 2.2 建议补齐的配套属性（支撑版本升级、网络配置与运维监控）

| 标识符 | 名称 | 类型 | 读写 | 约束 / 单位 | 为什么需要补充 |
| :--- | :--- | :---: | :---: | :--- | :--- |
| `firmware_version` | 当前固件版本 | `string` | `r` | 如 `"1.2.0"` | **强依赖**：配合「下发版本通知」服务，设备上线/升级后上报，云端才能校验版本闭环 |
| `hardware_version` | 硬件型号/版本 | `string` | `r` | 如 `"ESP32-S3-V2"` | 区分 S3/C3 或不同硬件批次，防止刷错固件 |
| `gps_interval_ms` | GPS 上报周期 | `int` | `rw` | `100..600000` `ms` | 对应 `set_gps`，默认 `60000` ms |
| `ip_mode` | 网络地址模式 | `enum` | `rw` | `dhcp` / `static` | 对应 `set_ip_mode` / `get_info` |
| `local_ip` | 本机实际 IP | `string` | `r` | IPv4 | 对应 `get_info` |
| `local_data_port` | 本地数据监听端口 | `int` | `rw` | `1..65535` | 对应 `set_local`，默认 `8888` |
| `mac_address` | 网口 MAC 地址 | `string` | `r` | 6 字节十六进制 | 对应 `set_mac` / `get_info` |
| `cellular_status` | 4G 模组状态 | `struct` | `r` | `imei`/`csq`/`online` | 排查 4G 弱网掉线与 `SN=""` 问题 |
| `hardware_health` | 硬件健康状态 | `struct` | `r` | `status`/`gps`/`cellular`/`wifi_sniffer`/`ble_sniffer` | 呈现设备当前各硬件模块实时健康态（故障变红、自愈恢复变绿），与 `device_fault` 事件互补 |
| `uptime_s` | 设备运行时长 | `int` | `r` | `>= 0` `s` | 判断设备是否异常重启，辅助解释 `capture_time_ms` 归零 |

---

## 3. 事件定义（Events）

事件用于上报**瞬时发生的业务事实或异常通知**，写入时序表 `iot_event_logs` 并经规则引擎转发至下游业务系统（Redis Stream / Webhook）。

### 3.1 核心必选事件：`rid_detected`（级别 `INFO`，QoS 0）

承载 ESP32-C3 监听解析到的单条无人机 Remote ID 广播记录。为兼容新旧国标（`GB 46750-2025` 与 `GB 42590-2023`），保持与硬件 JSON 高度一致，同时明确 `drone_class` 的跨标准语义差异（推荐拆出 `weight_class` / `ua_type` 或由消费侧按 `standard` 分支解析）。

#### (1) 元数据字段
| 字段 | 类型 | 必填 | 说明与注意事项 |
| :--- | :---: | :---: | :--- |
| `detector_sn` | `string` | 是 | 接收站 4G IMEI（原顶层 `SN`，**非无人机序列号**） |
| `standard` | `string` | 是 | 协议标准：`GB 46750-2025` 或 `GB 42590-2023` |
| `source_type` | `string` | 是 | 无线承载：`wifi` 或 `ble` |
| `channel` | `int` | 否 | Wi-Fi 实际信道；BLE 固定标记 `37`（代表 37/38/39 轮换） |
| `channel_desc` | `string` | 否 | `2.4GHz` / `5GHz` / `BLE 广播信道组 (37/38/39)` |
| `capture_time_ms` | `int` | 否 | 设备启动后的 `millis()`（重启归零，49.7 天回绕，非 Unix 时间） |
| `source_mac` | `string` | 否 | 帧源 MAC / BLE 广播地址（BLE 可能为随机地址） |
| `rssi_dbm` | `int` | 否 | 接收信号强度（dBm，负数） |
| `protocol_version` | `string` | 否 | 新国标 `V1.x`，旧国标固定 `V1.2` |
| `serial_number` | `string \| null` | 否 | 无人机序列号 / UASID |
| `drone_model` | `string \| null` | 否 | 固件按 `serial_number` 前 8 位本地映射的机型 |
| `real_name_registration` | `string \| null` | 否 | 新国标实名登记标识片段（旧国标固定 `null`） |
| `operation_category` | `string \| null` | 否 | 新国标运行分类：`未定义`/`开放类`/`特定类`/`审定类` |
| `drone_class` | `string \| null` | 否 | **跨标准不同义**：新国标为重量级别（`微型/轻型/小型/中型/大型`），旧国标为航空器类型（`多旋翼/固定翼/...`） |
| `operator_id` | `string \| null` | 否 | 仅旧国标分支输出 |
| `timestamp_ms` | `int \| null` | 否 | RID 载荷时间戳（跨标准语义不统一，不可直接混合排序） |
| `timestamp_accuracy` | `int \| null` | 否 | 时间精度等级码（非毫秒数） |

#### (2) `gcs` 地面控制站 / 起飞点对象
| 字段 | 类型 | 单位 | 说明 |
| :--- | :---: | :---: | :--- |
| `gcs.type` | `string \| null` | - | `起飞点` / `地面控制站` / `固定位置`（旧国标） |
| `gcs.longitude` | `double \| null` | `°` | 经度，7 位小数，东经为正 |
| `gcs.latitude` | `double \| null` | `°` | 纬度，7 位小数，北纬为正 |
| `gcs.altitude` | `double \| null` | `m` | 大地高（`<= -1000` 输出 `null`） |

#### (3) `drone` 无人机姿态与位置对象
| 字段 | 类型 | 单位 | 说明 |
| :--- | :---: | :---: | :--- |
| `drone.longitude` | `double \| null` | `°` | 无人机经度 |
| `drone.latitude` | `double \| null` | `°` | 无人机纬度 |
| `drone.track_angle` | `double \| null` | `°` | 真北航迹角（`0 ~ 360`） |
| `drone.ground_speed` | `double \| null` | `m/s` | 水平地速 |
| `drone.relative_altitude` | `double \| null` | `m` | 相对高度（非海拔） |
| `drone.vertical_speed` | `double \| null` | `m/s` | 垂直速度 |
| `drone.altitude` | `double \| null` | `m` | 无人机大地/几何高度 |
| `drone.barometric_altitude` | `double \| null` | `m` | 气压高度 |

#### (4) `status` 运行状态与精度对象
| 字段 | 类型 | 说明 |
| :--- | :---: | :--- |
| `status.operation_status` | `string \| null` | `未知` / `地面` / `空中` / `紧急` / `RID故障` / `紧急RID故障` |
| `status.coordinate_system` | `string \| null` | `WGS-84` 或 `CGCS2000` |
| `status.horizontal_accuracy` | `int \| null` | 水平精度等级码（非米数） |
| `status.vertical_accuracy` | `int \| null` | 垂直精度等级码 |
| `status.speed_accuracy` | `int \| null` | 速度精度等级码 |

**上报 JSON 示例**（Topic：`sys/esp32_rid_detector/864804079386173/thing/event/rid_detected/post`）：
```json
{
  "level": "INFO",
  "params": {
    "detector_sn": "864804079386173",
    "standard": "GB 46750-2025",
    "source_type": "wifi",
    "channel": 6,
    "channel_desc": "2.4GHz",
    "capture_time_ms": 150368506,
    "source_mac": "8C:1E:D9:3B:AE:1D",
    "rssi_dbm": -71,
    "protocol_version": "V1.0",
    "serial_number": "1581F8HGX261H00A1CJ1",
    "drone_model": "Matrice 4TD",
    "real_name_registration": null,
    "operation_category": "未定义",
    "drone_class": "轻型",
    "gcs": {
      "type": "地面控制站",
      "longitude": 113.8762366,
      "latitude": 22.7441417,
      "altitude": 49.5
    },
    "drone": {
      "longitude": 113.8765335,
      "latitude": 22.7364902,
      "track_angle": 309.9,
      "ground_speed": 10.9,
      "relative_altitude": 118.0,
      "vertical_speed": 0.0,
      "altitude": 168.0,
      "barometric_altitude": 124.0
    },
    "status": {
      "operation_status": "空中",
      "coordinate_system": "WGS-84",
      "horizontal_accuracy": 12,
      "vertical_accuracy": 2,
      "speed_accuracy": 4
    },
    "timestamp_ms": 1795415804000,
    "timestamp_accuracy": 1
  }
}
```

> **架构边界说明**：无人机异常状态告警（如 `operation_status` 为 `紧急` / `RID故障`）、禁飞区闯入告警、黑名单告警属于**业务规则**，由下游低空业务系统消费 `rid_detected` 后结合架次会话做去重告警，不在 IoT 平台层重复拆分告警事件。

### 3.2 建议补齐的配套事件

| 事件标识符 | 名称 | 级别 | 关键载荷字段 | 为什么需要补充 |
| :--- | :--- | :---: | :--- | :--- |
| `ota_progress` | 固件升级进度/结果 | `INFO` / `ERROR` | `task_id`, `target_version`, `stage`(`downloading`/`verifying`/`rebooting`/`success`/`failed`), `progress`(0..100), `err_msg` | **强依赖**：下发版本通知后，OTA 下载校验耗时较长（超过 5s 服务同步超时），必须通过事件异步回报最终成败 |
| `device_fault` | 终端硬件异常事件 | `ERROR` | `module`(`gps`/`4g`/`wifi_sniffer`/`ble_sniffer`), `code`, `message` | 及时发现 GPS 天线断路、C3 串口断流、看门狗异常复位等现场故障 |

---

## 4. 服务定义（Services）

服务用于云端主动下发指令到设备，所有调用均通过 `req_id` 实现请求与回执关联。

### 4.1 核心必选服务：`ota_notify`（下发固件版本通知）

云端通知设备有新固件版本可供升级；设备校验版本号与参数合法后立即回复回执（`ok: true`），随后在后台异步拉取固件并通过 `ota_progress` 事件上报进度。

| 入参 (`inputs`) | 类型 | 必填 | 约束 / 说明 |
| :--- | :---: | :---: | :--- |
| `task_id` | `string` | 是 | 升级任务 ID，用于关联后续 `ota_progress` 事件 |
| `version` | `string` | 是 | 目标固件版本号，如 `"1.3.0"` |
| `download_url` | `string` | 是 | 固件包下载 URL（HTTP/HTTPS） |
| `sha256` | `string` | 是 | 固件文件 SHA-256 校验值（防 4G 传输损坏或被篡改） |
| `size_bytes` | `int` | 否 | 固件字节大小（用于端侧预检 Flash 分区空间） |
| `force` | `bool` | 否 | 是否强制升级（默认 `false`；为 `true` 时允许同版本重刷或降级） |
| `release_notes` | `string` | 否 | 版本说明（可选） |

**下发 JSON 示例**（Topic：`sys/esp32_rid_detector/866123456789012/thing/service/ota_notify/invoke`）：
```json
{
  "req_id": "req-ota-20261201-001",
  "service": "ota_notify",
  "params": {
    "task_id": "ota_20261201_v130",
    "version": "1.3.0",
    "download_url": "https://ota.example.com/fw/esp32_rid_v1.3.0.bin",
    "sha256": "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
    "size_bytes": 1248576,
    "force": false
  }
}
```

**回执 JSON 示例**（Topic：`sys/esp32_rid_detector/866123456789012/thing/service/ota_notify/reply`）：
```json
{
  "req_id": "req-ota-20261201-001",
  "ok": true,
  "accepted": true,
  "current_version": "1.2.0"
}
```

### 4.2 建议补齐的配套服务（对齐硬件控制口 8 条指令 + 远程重启）

> **通用回执与行为约定**：
> - 所有服务调用通过 `sys/{productKey}/{deviceKey}/thing/service/{serviceId}/invoke` 下发，通过 `.../reply` 回执并原样带回 `req_id`。
> - 成功回执包含 `"ok": true`；失败回执统一返回：
>   ```json
>   {"req_id": "req-xxx", "ok": false, "err": "invalid_param", "msg": "具体错误说明"}
>   ```
> - 指令名与字段名**区分大小写**；若经硬件控制口 TCP `8889` 转发，单行 JSON 上限 **768 字节**，最多同时 2 个客户端。
> - `set_local` / `set_ip_mode` / `set_mac` 等网络变更类指令，设备通常**先返回回执，再延迟约 300 ms 生效**；修改 IP 或切换 DHCP 后需按新地址重连。

#### 4.2.1 `get_info` — 查询设备、网络与推送状态
- **入参**：无必填参数（`params: {}`）。
- **行为与返回**：返回 MAC、SN（4G IMEI）、本地配置和实际 IP、数据监听端口、主动推送目标与连接状态、推送统计、GPS 发送周期、4G 模组状态、持久化及待生效状态，以及建议补充的 `firmware_version`。**注意：不返回 GPS 经纬度快照**（经纬度通过 `gps` 属性上报获取）。
- **下发示例**：
  ```json
  {"req_id": "req-info-001", "service": "get_info", "params": {}}
  ```
- **回执示例**：
  ```json
  {
    "req_id": "req-info-001",
    "ok": true,
    "sn": "866123456789012",
    "mac": "02:11:22:33:44:55",
    "firmware_version": "1.2.0",
    "ip_mode": "dhcp",
    "local_ip": "192.168.1.20",
    "local_data_port": 8888,
    "gps_interval_ms": 60000,
    "push": {"enable": true, "host": "192.168.1.100", "port": 9000, "connected": true, "tx_count": 1280},
    "cellular": {"ready": true, "imei": "866123456789012", "csq": 24},
    "persisted": true,
    "pending_apply": false
  }
  ```

#### 4.2.2 `set_gps` — 修改 GPS JSON 发送间隔
| 入参 | 类型 | 必填 | 约束 / 说明 |
| :--- | :---: | :---: | :--- |
| `interval_ms` | `int` | 是 | 范围 `100..600000`（单位 `ms`）；默认 `60000` ms |
- **行为**：同时影响本地数据口（TCP 8888）与主动推送的 GPS 发送周期，写入 NVS **掉电保持**。
- **下发示例**：
  ```json
  {"req_id": "req-gps-001", "service": "set_gps", "params": {"interval_ms": 10000}}
  ```
- **回执示例**：
  ```json
  {"req_id": "req-gps-001", "ok": true, "interval_ms": 10000}
  ```

#### 4.2.3 `set_local` — 修改本机静态 IP 或本地数据监听端口
| 入参 | 类型 | 必填 | 约束 / 说明 |
| :--- | :---: | :---: | :--- |
| `ip` | `string` | 否 | 合法 IPv4；**仅静态 IP 模式（`static`）下允许修改** |
| `port` | `int` | 否 | 范围 `1..65535`；修改的是**本地数据监听口**（默认 8888，非控制口 8889） |
- **行为**：`ip`、`port` **至少提供一个**；回复后延迟约 `300 ms` 生效。
- **下发示例**：
  ```json
  {"req_id": "req-local-001", "service": "set_local", "params": {"ip": "192.168.1.20", "port": 8890}}
  ```
- **回执示例**：
  ```json
  {"req_id": "req-local-001", "ok": true, "ip": "192.168.1.20", "port": 8890, "apply_delay_ms": 300}
  ```

#### 4.2.4 `set_ip_mode` — 切换静态 IP / DHCP
| 入参 | 类型 | 必填 | 约束 / 说明 |
| :--- | :---: | :---: | :--- |
| `mode` | `enum` | 是 | `"dhcp"` 或 `"static"` |
| `ip` | `string` | 条件必填 | `mode="static"` 时必填 |
| `netmask` | `string` | 条件必填 | `mode="static"` 时必填 |
| `gw` | `string` | 否 | 网关地址；不填则沿用当前值 |
- **行为**：回复后延迟约 `300 ms` 生效；切换后客户端需按新 IP 重连。
- **下发示例（切 DHCP / 切静态）**：
  ```json
  {"req_id": "req-ipm-001", "service": "set_ip_mode", "params": {"mode": "dhcp"}}
  ```
  ```json
  {"req_id": "req-ipm-002", "service": "set_ip_mode", "params": {"mode": "static", "ip": "192.168.1.12", "netmask": "255.255.255.0", "gw": "192.168.1.1"}}
  ```
- **回执示例**：
  ```json
  {"req_id": "req-ipm-002", "ok": true, "mode": "static", "apply_delay_ms": 300}
  ```

#### 4.2.5 `set_push` — 配置主动推送目标与开关
| 入参 | 类型 | 必填 | 约束 / 说明 |
| :--- | :---: | :---: | :--- |
| `host` | `string` | 否 | 目标主机 IP 或域名（硬件兼容旧字段名 `ip`） |
| `port` | `int` | 否 | 范围 `1..65535` |
| `enable` | `bool` | 否 | 主动推送开关（默认关闭） |
- **行为**：`host`、`port`、`enable` **至少提供一个**；提供 `host` 而未提供 `enable` 时自动开启；开启时必须已有有效目标和非零端口；设备根据目标网段自动选择以太网或 4G 路由。
- **下发示例（开启 / 关闭）**：
  ```json
  {"req_id": "req-push-001", "service": "set_push", "params": {"host": "192.168.1.100", "port": 9000, "enable": true}}
  ```
  ```json
  {"req_id": "req-push-002", "service": "set_push", "params": {"enable": false}}
  ```
- **回执示例**：
  ```json
  {"req_id": "req-push-001", "ok": true, "host": "192.168.1.100", "port": 9000, "enable": true}
  ```

#### 4.2.6 `set_sources` — 选择主动推送的数据来源
| 入参 | 类型 | 必填 | 约束 / 说明 |
| :--- | :---: | :---: | :--- |
| `sources` | `array` | 是 | 标准物模型统一使用字符串数组，如 `["rid","gps"]` 或 `["gps"]`（硬件底层亦兼容字符串或位掩码：`rid=1`、`gps=2`、`uart=4`、`all=7`） |
- **行为**：不可为空或 `0`；`uart` 已停用无数据；**仅影响主动推送，不过滤本地数据口（TCP 8888）**。
- **下发示例**：
  ```json
  {"req_id": "req-src-001", "service": "set_sources", "params": {"sources": ["rid", "gps"]}}
  ```
- **回执示例**：
  ```json
  {"req_id": "req-src-001", "ok": true, "sources": ["rid", "gps"], "mask": 3}
  ```

#### 4.2.7 `set_proto` — 选择推送协议插件
| 入参 | 类型 | 必填 | 约束 / 说明 |
| :--- | :---: | :---: | :--- |
| `proto` | `enum` | 是 | `"raw_tcp"`（当前固件已注册）或 `"mqtt"`（直连 MQTT 演进预留） |
- **下发示例**：
  ```json
  {"req_id": "req-proto-001", "service": "set_proto", "params": {"proto": "raw_tcp"}}
  ```
- **回执示例**：
  ```json
  {"req_id": "req-proto-001", "ok": true, "proto": "raw_tcp"}
  ```

#### 4.2.8 `set_mac` — 设置网口 MAC 或恢复出厂 MAC
| 入参 | 类型 | 必填 | 约束 / 说明 |
| :--- | :---: | :---: | :--- |
| `mac` | `string` | 条件必填 | 支持冒号、短横线或连续 12 位十六进制；**必须为合法单播地址**（不能全 0、不能全 FF、首字节最低位不能为 1） |
| `factory` | `bool` | 条件必填 | 传 `true` 恢复出厂 MAC；**与 `mac` 互斥，不可同时提供** |
- **行为**：回复后延迟约 `300 ms` 生效。
- **下发示例（自定义 / 恢复出厂）**：
  ```json
  {"req_id": "req-mac-001", "service": "set_mac", "params": {"mac": "02:11:22:33:44:55"}}
  ```
  ```json
  {"req_id": "req-mac-002", "service": "set_mac", "params": {"factory": true}}
  ```
- **回执示例**：
  ```json
  {"req_id": "req-mac-001", "ok": true, "mac": "02:11:22:33:44:55", "apply_delay_ms": 300}
  ```

#### 4.2.9 `reboot` — 远程软重启（运维建议补充）
| 入参 | 类型 | 必填 | 约束 / 说明 |
| :--- | :---: | :---: | :--- |
| `delay_ms` | `int` | 否 | 延迟重启毫秒数，范围 `0..10000`（默认 `500` ms，确保先发出 MQTT 回执再复位） |
- **下发示例**：
  ```json
  {"req_id": "req-reboot-001", "service": "reboot", "params": {"delay_ms": 500}}
  ```
- **回执示例**：
  ```json
  {"req_id": "req-reboot-001", "ok": true, "reboot_in_ms": 500}
  ```

---

## 5. 完整可导入 TSL JSON（直接适配 `iot-platform` / `iot-console`）

```json
{
  "version": "1.0",
  "properties": [
    {
      "identifier": "gps",
      "name": "设备自身GPS定位",
      "dataType": "struct",
      "accessMode": "r",
      "specs": [
        { "identifier": "detector_sn", "name": "设备序列号(4G IMEI)", "dataType": "string" },
        { "identifier": "lat", "name": "纬度", "dataType": "double", "min": -90, "max": 90, "unit": "°" },
        { "identifier": "lon", "name": "经度", "dataType": "double", "min": -180, "max": 180, "unit": "°" },
        { "identifier": "alt_m", "name": "海拔高度", "dataType": "double", "unit": "m" },
        { "identifier": "geoid_m", "name": "大地水准面差距", "dataType": "double", "unit": "m" },
        { "identifier": "speed_kmh", "name": "对地速度", "dataType": "double", "min": 0, "unit": "km/h" },
        { "identifier": "course_deg", "name": "真北航向", "dataType": "double", "min": 0, "max": 360, "unit": "°" },
        { "identifier": "fixq", "name": "定位质量标志", "dataType": "int", "min": 0, "max": 9 },
        { "identifier": "sats", "name": "参与定位卫星数", "dataType": "int", "min": 0, "max": 64 },
        { "identifier": "hdop", "name": "水平精度因子", "dataType": "double", "min": 0 },
        { "identifier": "gps_utc_time_ms", "name": "UTC定位时间戳", "dataType": "long", "min": 0, "unit": "ms" }
      ]
    },
    { "identifier": "firmware_version", "name": "当前固件版本", "dataType": "string", "accessMode": "r" },
    { "identifier": "hardware_version", "name": "硬件版本", "dataType": "string", "accessMode": "r" },
    { "identifier": "gps_interval_ms", "name": "GPS发送周期", "dataType": "int", "accessMode": "rw", "min": 100, "max": 600000, "unit": "ms" },
    { "identifier": "ip_mode", "name": "网络地址模式", "dataType": "enum", "accessMode": "rw", "enumValues": ["dhcp", "static"] },
    { "identifier": "local_ip", "name": "本机实际IP", "dataType": "string", "accessMode": "r" },
    { "identifier": "local_data_port", "name": "本地数据监听端口", "dataType": "int", "accessMode": "rw", "min": 1, "max": 65535 },
    { "identifier": "mac_address", "name": "网口MAC地址", "dataType": "string", "accessMode": "r" },
    {
      "identifier": "cellular_status",
      "name": "4G模组状态",
      "dataType": "struct",
      "accessMode": "r",
      "specs": [
        { "identifier": "imei", "name": "4G模组IMEI", "dataType": "string" },
        { "identifier": "csq", "name": "信号强度(CSQ)", "dataType": "int", "min": 0, "max": 31 },
        { "identifier": "online", "name": "4G联网状态", "dataType": "bool" }
      ]
    },
    {
      "identifier": "hardware_health",
      "name": "硬件健康状态",
      "dataType": "struct",
      "accessMode": "r",
      "specs": [
        { "identifier": "status", "name": "总体健康状态", "dataType": "enum", "enumValues": ["normal", "degraded", "fault"] },
        { "identifier": "gps", "name": "GPS模块状态", "dataType": "enum", "enumValues": ["ok", "fault"] },
        { "identifier": "cellular", "name": "4G模组状态", "dataType": "enum", "enumValues": ["ok", "fault"] },
        { "identifier": "wifi_sniffer", "name": "Wi-Fi监听模块状态", "dataType": "enum", "enumValues": ["ok", "fault"] },
        { "identifier": "ble_sniffer", "name": "BLE监听模块状态", "dataType": "enum", "enumValues": ["ok", "fault"] }
      ]
    },
    { "identifier": "uptime_s", "name": "设备运行时长", "dataType": "int", "accessMode": "r", "min": 0, "unit": "s" }
  ],
  "events": [
    {
      "identifier": "rid_detected",
      "name": "无人机RID侦测事件",
      "level": "INFO",
      "outputs": [
        { "identifier": "detector_sn", "name": "接收站4G IMEI", "dataType": "string" },
        { "identifier": "standard", "name": "协议标准", "dataType": "enum", "enumValues": ["GB 46750-2025", "GB 42590-2023"] },
        { "identifier": "source_type", "name": "无线承载", "dataType": "enum", "enumValues": ["wifi", "ble"] },
        { "identifier": "channel", "name": "接收信道", "dataType": "int", "min": 0 },
        { "identifier": "channel_desc", "name": "信道描述", "dataType": "string" },
        { "identifier": "capture_time_ms", "name": "设备运行毫秒(millis)", "dataType": "long", "min": 0, "unit": "ms" },
        { "identifier": "source_mac", "name": "广播源MAC", "dataType": "string" },
        { "identifier": "rssi_dbm", "name": "接收信号强度", "dataType": "int", "unit": "dBm" },
        { "identifier": "protocol_version", "name": "协议版本", "dataType": "string" },
        { "identifier": "serial_number", "name": "无人机序列号", "dataType": "string" },
        { "identifier": "drone_model", "name": "无人机机型", "dataType": "string" },
        { "identifier": "real_name_registration", "name": "实名登记标识", "dataType": "string" },
        { "identifier": "operation_category", "name": "运行分类", "dataType": "string" },
        { "identifier": "drone_class", "name": "无人机分类(按standard解读)", "dataType": "string" },
        { "identifier": "operator_id", "name": "操作员ID(旧国标)", "dataType": "string" },
        { "identifier": "timestamp_ms", "name": "RID载荷时间戳", "dataType": "long", "unit": "ms" },
        { "identifier": "timestamp_accuracy", "name": "时间精度等级码", "dataType": "int" },
        {
          "identifier": "gcs",
          "name": "地面控制站/起飞点",
          "dataType": "struct",
          "specs": [
            { "identifier": "type", "name": "位置类型", "dataType": "string" },
            { "identifier": "longitude", "name": "经度", "dataType": "double", "min": -180, "max": 180, "unit": "°" },
            { "identifier": "latitude", "name": "纬度", "dataType": "double", "min": -90, "max": 90, "unit": "°" },
            { "identifier": "altitude", "name": "大地高", "dataType": "double", "unit": "m" }
          ]
        },
        {
          "identifier": "drone",
          "name": "无人机位置与姿态",
          "dataType": "struct",
          "specs": [
            { "identifier": "longitude", "name": "经度", "dataType": "double", "min": -180, "max": 180, "unit": "°" },
            { "identifier": "latitude", "name": "纬度", "dataType": "double", "min": -90, "max": 90, "unit": "°" },
            { "identifier": "track_angle", "name": "真北航迹角", "dataType": "double", "min": 0, "max": 360, "unit": "°" },
            { "identifier": "ground_speed", "name": "水平地速", "dataType": "double", "min": 0, "unit": "m/s" },
            { "identifier": "relative_altitude", "name": "相对高度", "dataType": "double", "unit": "m" },
            { "identifier": "vertical_speed", "name": "垂直速度", "dataType": "double", "unit": "m/s" },
            { "identifier": "altitude", "name": "大地/几何高度", "dataType": "double", "unit": "m" },
            { "identifier": "barometric_altitude", "name": "气压高度", "dataType": "double", "unit": "m" }
          ]
        },
        {
          "identifier": "status",
          "name": "运行状态与精度",
          "dataType": "struct",
          "specs": [
            { "identifier": "operation_status", "name": "飞行状态", "dataType": "string" },
            { "identifier": "coordinate_system", "name": "坐标参考系", "dataType": "enum", "enumValues": ["WGS-84", "CGCS2000"] },
            { "identifier": "horizontal_accuracy", "name": "水平精度等级码", "dataType": "int" },
            { "identifier": "vertical_accuracy", "name": "垂直精度等级码", "dataType": "int" },
            { "identifier": "speed_accuracy", "name": "速度精度等级码", "dataType": "int" }
          ]
        }
      ]
    },
    {
      "identifier": "ota_progress",
      "name": "固件升级进度与结果",
      "level": "INFO",
      "outputs": [
        { "identifier": "task_id", "name": "升级任务ID", "dataType": "string" },
        { "identifier": "target_version", "name": "目标版本号", "dataType": "string" },
        { "identifier": "stage", "name": "当前阶段", "dataType": "enum", "enumValues": ["downloading", "verifying", "rebooting", "success", "failed"] },
        { "identifier": "progress", "name": "升级进度", "dataType": "int", "min": 0, "max": 100, "unit": "%" },
        { "identifier": "err_msg", "name": "失败原因", "dataType": "string" }
      ]
    },
    {
      "identifier": "device_fault",
      "name": "终端硬件异常事件",
      "level": "ERROR",
      "outputs": [
        { "identifier": "module", "name": "故障模块", "dataType": "enum", "enumValues": ["gps", "4g", "wifi_sniffer", "ble_sniffer", "watchdog"] },
        { "identifier": "code", "name": "错误码", "dataType": "string" },
        { "identifier": "message", "name": "故障描述", "dataType": "string" }
      ]
    }
  ],
  "services": [
    {
      "identifier": "ota_notify",
      "name": "下发固件版本升级通知",
      "inputs": [
        { "identifier": "task_id", "dataType": "string", "required": true },
        { "identifier": "version", "dataType": "string", "required": true },
        { "identifier": "download_url", "dataType": "string", "required": true },
        { "identifier": "sha256", "dataType": "string", "required": true },
        { "identifier": "size_bytes", "dataType": "int", "required": false, "min": 1 },
        { "identifier": "force", "dataType": "bool", "required": false },
        { "identifier": "release_notes", "dataType": "string", "required": false }
      ],
      "outputs": [
        { "identifier": "accepted", "name": "是否受理升级", "dataType": "bool" },
        { "identifier": "current_version", "name": "当前固件版本", "dataType": "string" }
      ]
    },
    {
      "identifier": "get_info",
      "name": "查询设备、网络和推送状态",
      "inputs": [],
      "outputs": [
        { "identifier": "sn", "name": "4G IMEI", "dataType": "string" },
        { "identifier": "mac", "name": "网口MAC", "dataType": "string" },
        { "identifier": "firmware_version", "name": "固件版本", "dataType": "string" },
        { "identifier": "ip_mode", "name": "网络模式", "dataType": "enum", "enumValues": ["dhcp", "static"] },
        { "identifier": "local_ip", "name": "本机实际IP", "dataType": "string" },
        { "identifier": "local_data_port", "name": "本地数据端口", "dataType": "int" },
        { "identifier": "gps_interval_ms", "name": "GPS发送周期", "dataType": "int", "unit": "ms" },
        {
          "identifier": "push",
          "name": "主动推送状态",
          "dataType": "struct",
          "specs": [
            { "identifier": "enable", "name": "推送开关", "dataType": "bool" },
            { "identifier": "host", "name": "目标主机", "dataType": "string" },
            { "identifier": "port", "name": "目标端口", "dataType": "int", "min": 1, "max": 65535 },
            { "identifier": "connected", "name": "当前连接状态", "dataType": "bool" },
            { "identifier": "tx_count", "name": "累计推送条数", "dataType": "long", "min": 0 }
          ]
        },
        {
          "identifier": "cellular",
          "name": "4G模组状态",
          "dataType": "struct",
          "specs": [
            { "identifier": "ready", "name": "模组就绪状态", "dataType": "bool" },
            { "identifier": "imei", "name": "4G模组IMEI", "dataType": "string" },
            { "identifier": "csq", "name": "信号强度(CSQ)", "dataType": "int", "min": 0, "max": 31 }
          ]
        },
        { "identifier": "persisted", "name": "是否已持久化", "dataType": "bool" },
        { "identifier": "pending_apply", "name": "是否存在待生效配置", "dataType": "bool" }
      ]
    },
    {
      "identifier": "set_gps",
      "name": "修改GPS发送间隔",
      "inputs": [
        { "identifier": "interval_ms", "dataType": "int", "required": true, "min": 100, "max": 600000 }
      ],
      "outputs": [
        { "identifier": "interval_ms", "name": "生效后的GPS周期", "dataType": "int", "unit": "ms" }
      ]
    },
    {
      "identifier": "set_local",
      "name": "修改本机静态IP或数据监听端口",
      "inputs": [
        { "identifier": "ip", "dataType": "string", "required": false },
        { "identifier": "port", "dataType": "int", "required": false, "min": 1, "max": 65535 }
      ],
      "outputs": [
        { "identifier": "ip", "name": "配置IP", "dataType": "string" },
        { "identifier": "port", "name": "配置端口", "dataType": "int" },
        { "identifier": "apply_delay_ms", "name": "延迟生效时间", "dataType": "int", "unit": "ms" }
      ]
    },
    {
      "identifier": "set_ip_mode",
      "name": "切换静态IP/DHCP",
      "inputs": [
        { "identifier": "mode", "dataType": "enum", "required": true, "enumValues": ["dhcp", "static"] },
        { "identifier": "ip", "dataType": "string", "required": false },
        { "identifier": "netmask", "dataType": "string", "required": false },
        { "identifier": "gw", "dataType": "string", "required": false }
      ],
      "outputs": [
        { "identifier": "mode", "name": "目标网络模式", "dataType": "enum", "enumValues": ["dhcp", "static"] },
        { "identifier": "apply_delay_ms", "name": "延迟生效时间", "dataType": "int", "unit": "ms" }
      ]
    },
    {
      "identifier": "set_push",
      "name": "配置主动推送目标与开关",
      "inputs": [
        { "identifier": "host", "dataType": "string", "required": false },
        { "identifier": "port", "dataType": "int", "required": false, "min": 1, "max": 65535 },
        { "identifier": "enable", "dataType": "bool", "required": false }
      ],
      "outputs": [
        { "identifier": "host", "name": "推送目标主机", "dataType": "string" },
        { "identifier": "port", "name": "推送目标端口", "dataType": "int" },
        { "identifier": "enable", "name": "推送开关状态", "dataType": "bool" }
      ]
    },
    {
      "identifier": "set_sources",
      "name": "选择主动推送的数据来源",
      "inputs": [
        { "identifier": "sources", "dataType": "array", "required": true }
      ],
      "outputs": [
        { "identifier": "sources", "name": "生效数据源列表", "dataType": "array" },
        { "identifier": "mask", "name": "数据源位掩码", "dataType": "int" }
      ]
    },
    {
      "identifier": "set_proto",
      "name": "选择推送协议插件",
      "inputs": [
        { "identifier": "proto", "dataType": "enum", "required": true, "enumValues": ["raw_tcp", "mqtt"] }
      ],
      "outputs": [
        { "identifier": "proto", "name": "生效协议插件", "dataType": "enum", "enumValues": ["raw_tcp", "mqtt"] }
      ]
    },
    {
      "identifier": "set_mac",
      "name": "设置网口MAC或恢复出厂MAC",
      "inputs": [
        { "identifier": "mac", "dataType": "string", "required": false },
        { "identifier": "factory", "dataType": "bool", "required": false }
      ],
      "outputs": [
        { "identifier": "mac", "name": "生效MAC地址", "dataType": "string" },
        { "identifier": "apply_delay_ms", "name": "延迟生效时间", "dataType": "int", "unit": "ms" }
      ]
    },
    {
      "identifier": "reboot",
      "name": "远程软重启设备",
      "inputs": [
        { "identifier": "delay_ms", "dataType": "int", "required": false, "min": 0, "max": 10000 }
      ],
      "outputs": [
        { "identifier": "reboot_in_ms", "name": "倒计时重启时间", "dataType": "int", "unit": "ms" }
      ]
    }
  ]
}
```

---

## 6. 联调必看：硬件协议 6 个关键避坑点

1. **`SN` 与 `rid.serial_number` 严禁混淆**：顶层 `SN` 是侦测站的 4G IMEI（可能为 `""` 需用 `deviceKey` 兜底）；`rid.serial_number` 才是无人机识别码。
2. **GPS 无效定位过滤**：`gps.fixq == 0` 或 `lat`/`lon` 为 `null` 时不可覆盖设备影子坐标；`gps.date` + `gps.time` 统一合并为 13 位 UTC Unix 毫秒时间戳 `gps_utc_time_ms`（ESP32 端务必用 `int64_t` 计算）。
3. **`rid.drone_class` 跨国标不同义**：`GB 46750-2025` 表示重量等级（微型/轻型/小型/中型/大型），`GB 42590-2023` 表示航空器类型（多旋翼/固定翼等），消费侧必须结合 `standard` 区分。
4. **主时间轴以服务端接收时间为准**：`capture_time_ms` 是设备 `millis()`（重启归零、49.7 天回绕），`timestamp_ms` 跨标准语义不统一，切勿直接用于跨站排序。
5. **高度字段不可混用**：`gps.geoid_m` 是大地水准面差距（非离地高度）；无人机 `relative_altitude`（相对高）、`altitude`（大地高）、`barometric_altitude`（气压高）参考面各不相同。
6. **控制指令生效延迟与字节上限**：若经控制口执行 `set_local` / `set_ip_mode` / `set_mac`，设备先回复再延迟约 `300 ms` 生效；单行指令不得超过 `768` 字节（因此 `ota_notify` 的 URL 与 `release_notes` 需注意长度）。
