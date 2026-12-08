# MQTT 3.1.1 CONNECT 报文与 Payload 格式说明

本文档说明设备侧手写 MQTT 3.1.1 握手时 `CONNECT` 报文及 `payload` 的二进制编码格式，对应仓库中的模拟器实现：

- Python 版：[device_simulator.py](../../simulators/python/device_simulator.py#L93-L118)（`StdlibMqttClient.connect`，原生 Socket 组装二进制帧）
- C 语言（ESP-IDF `esp_mqtt`）版：[device_simulator.c](../../simulators/c/device_simulator.c)（`device_simulator_start` 通过 `esp_mqtt_client_init` 自动封包）
- 服务端鉴权回调：[MqttWebhookController.java](../../iot-backend/src/main/java/com/iot/platform/mqtt/MqttWebhookController.java#L47-L73)

平台采用**一机一密**接入规范：

- `client_id`：`{productKey}:{deviceKey}`
- `username`：`{productKey}&{deviceKey}`
- `password`：`device_secret`

---

## 1. 连接参数明文（可直接填入 MQTTX / Paho / ESP-IDF）

以模拟器默认参数为例，明文连接参数如下：

```text
Host          : 120.236.3.246
Port          : 51883
Protocol      : MQTT 3.1.1
Clean Session : true
Keep Alive    : 60

client_id     : esp32_rid_detector:10001
username      : esp32_rid_detector&10001
password      : 12345678
will_topic    : sys/esp32_rid_detector/10001/thing/status
will_qos      : 1
will_payload  : {"online": false, "reason": "lwt"}
```

---

## 2. 字符串编码规则（`_encode_str`）

MQTT 3.1.1 中所有 UTF-8 字符串字段统一采用「**2 字节大端长度前缀 + UTF-8 原文字节**」格式，对应代码：

```python
def _encode_str(s: str) -> bytes:
    b = s.encode("utf-8")
    return struct.pack("!H", len(b)) + b
```

- `!`：网络字节序（大端 Big-Endian，高字节在前）
- `H`：2 字节无符号整数（`uint16`，范围 `0 ~ 65535`）
- 长度按 **UTF-8 编码后的字节数** 计算，而非字符数

### 编码示例

| 原始字符串 | UTF-8 字节数 | 输出 `bytes` | 十六进制（Hex） |
|---|---:|---|---|
| `"MQTT"` | 4 | `b'\x00\x04MQTT'` | `00 04 4D 51 54 54` |
| `"12345678"` | 8 | `b'\x00\x0812345678'` | `00 08 31 32 33 34 35 36 37 38` |
| `"esp32_rid_detector:10001"` | 24 | `b'\x00\x18esp32_rid_detector:10001'` | `00 18 65 73 70 33 32 5F 72 69 64 5F 64 65 74 65 63 74 6F 72 3A 31 30 30 30 31` |
| `"空中"` | 6 | `b'\x00\x06\xe7\xa9\xba\xe4\xb8\xad'` | `00 06 E7 A9 BA E4 B8 AD` |

---

## 3. `CONNECT` 完整报文结构

`CONNECT` 报文按字节顺序由 **固定报头 + 可变报头 + 有效载荷（`payload`）** 三部分组成：

```text
+-------------------------------------------------------------------+
| 1. 固定报头 (Fixed Header)                                         |
+-----------------+-------------------------------------------------+
| 0x10 (1字节)     | Remaining Length (1~4字节，变长编码)              |
| 类型=CONNECT(1) | = len(可变报头) + len(有效载荷)                    |
+-----------------+-------------------------------------------------+
| 2. 可变报头 (Variable Header，固定 10 字节)                         |
+----------------------+--------+--------+--------------------------+
| 00 04 "MQTT" (6字节) | 0x04   | flags  | keepalive (2字节大端)     |
| 协议名                | v3.1.1 | (1字节) | 如 60 -> 00 3C           |
+----------------------+--------+--------+--------------------------+
| 3. 有效载荷 (Payload，必须严格按此顺序拼接，每项均为 2字节长度+内容)  |
+-------------------------------------------------------------------+
| [2B长度][client_id]                                               |
| [2B长度][will_topic]     (仅当 flags 中 Will Flag = 1 时存在)        |
| [2B长度][will_payload]   (仅当 flags 中 Will Flag = 1 时存在)        |
| [2B长度][username]       (仅当 flags 中 Username Flag = 1 时存在)    |
| [2B长度][password]       (仅当 flags 中 Password Flag = 1 时存在)    |
+-------------------------------------------------------------------+
```

### 3.1 固定报头：`Remaining Length` 变长编码

每个字节低 7 位存放数值（每字节最多表示 `0~127`），最高位（`0x80`）作为延续位（`1` 表示后面还有字节，`0` 表示结束）。

以默认报文为例：可变报头 `10` 字节 + `payload` `141` 字节 = `151` 字节：

- `151 % 128 = 23`（`0x17`），因 `151 // 128 = 1 > 0`，置位延续位：`0x17 | 0x80 = 0x97`
- `1 % 128 = 1`（`0x01`），后续无字节：`0x01`
- 编码结果：`97 01`

### 3.2 可变报头：`Connect Flags`（1 字节）

```text
bit:  7        6        5          4    3     2         1            0
    +--------+--------+----------+----+-----+---------+------------+----------+
    | User   | Pass   | WillRet  | Will QoS | WillFlg | CleanSess  | Reserved |
    +--------+--------+----------+----+-----+---------+------------+----------+
```

| Bit | 名称 | 本项目取值 | 含义 |
|---:|---|---|---|
| 7 | User Name Flag | `1` | `payload` 中包含 `username` |
| 6 | Password Flag | `1` | `payload` 中包含 `password` |
| 5 | Will Retain | `0` | 遗嘱消息不保留 |
| 4..3 | Will QoS | `01` | 遗嘱消息 QoS = 1（未设遗嘱时为 `00`） |
| 2 | Will Flag | `1` | 携带遗嘱消息（未设遗嘱时为 `0`） |
| 1 | Clean Session | `1` | 每次连接重建洁净会话 |
| 0 | Reserved | `0` | 协议保留位，必须为 `0` |

- 无遗嘱：`0xC2`（二进制 `1100 0010`）
- 带遗嘱（默认）：`0xC2 | 0x0C = 0xCE`（二进制 `1100 1110`）

### 3.3 有效载荷（`payload`）拼接顺序

`payload` **不是 JSON，也没有分隔符**，而是一段按 MQTT 3.1.1 规范顺序首尾拼接的二进制字节流：

```text
payload =
    _encode_str(client_id)
  + _encode_str(will_topic)     # 若 Will Flag = 1
  + _encode_str(will_payload)   # 若 Will Flag = 1
  + _encode_str(username)       # 若 User Name Flag = 1
  + _encode_str(password)       # 若 Password Flag = 1
```

---

## 4. `payload` 逐字段拆解与完整十六进制示例

### 4.1 逐字段长度与内容表（共 141 字节）

| 顺序 | 字段 | 原文字节长 | 编码后总长 | 2 字节长度头（Hex） | 原文内容（UTF-8） |
|---:|---|---:|---:|---|---|
| 1 | `client_id` | 24 | 26 | `00 18` | `esp32_rid_detector:10001` |
| 2 | `will_topic` | 41 | 43 | `00 29` | `sys/esp32_rid_detector/10001/thing/status` |
| 3 | `will_payload` | 34 | 36 | `00 22` | `{"online": false, "reason": "lwt"}` |
| 4 | `username` | 24 | 26 | `00 18` | `esp32_rid_detector&10001` |
| 5 | `password` | 8 | 10 | `00 08` | `12345678` |

> 注：`device_simulator.py` 使用 `json.dumps({"online": False, "reason": "lwt"})`，冒号与逗号后带空格（34 字节）；[device_simulator.c](../../simulators/c/device_simulator.c) 中 `WILL_PAYLOAD` 使用紧凑 JSON `{"online":false,"reason":"lwt"}`（32 字节），两者均为合法 JSON。

### 4.2 原始字节形式与纯明文顺序

带 2 字节长度头的原始形式：

```text
\x00\x18esp32_rid_detector:10001\x00\x29sys/esp32_rid_detector/10001/thing/status\x00\x22{"online": false, "reason": "lwt"}\x00\x18esp32_rid_detector&10001\x00\x0812345678
```

去掉二进制长度头后，按顺序排列的 5 段明文：

```text
esp32_rid_detector:10001
sys/esp32_rid_detector/10001/thing/status
{"online": false, "reason": "lwt"}
esp32_rid_detector&10001
12345678
```

### 4.3 `payload` 十六进制 Dump（141 字节）

```text
0000: 00 18 65 73 70 33 32 5F 72 69 64 5F 64 65 74 65  |..esp32_rid_dete|
0010: 63 74 6F 72 3A 31 30 30 30 31 00 29 73 79 73 2F  |ctor:10001.)sys/|
0020: 65 73 70 33 32 5F 72 69 64 5F 64 65 74 65 63 74  |esp32_rid_detect|
0030: 6F 72 2F 31 30 30 30 31 2F 74 68 69 6E 67 2F 73  |or/10001/thing/s|
0040: 74 61 74 75 73 00 22 7B 22 6F 6E 6C 69 6E 65 22  |tatus."{"online"|
0050: 3A 20 66 61 6C 73 65 2C 20 22 72 65 61 73 6F 6E  |: false, "reason|
0060: 22 3A 20 22 6C 77 74 22 7D 00 18 65 73 70 33 32  |": "lwt"}..esp32|
0070: 5F 72 69 64 5F 64 65 74 65 63 74 6F 72 26 31 30  |_rid_detector&10|
0080: 30 30 31 00 08 31 32 33 34 35 36 37 38           |001..12345678|
```

### 4.4 完整 `CONNECT` 报文十六进制 Dump（154 字节 = 3B 固定报头 + 10B 可变报头 + 141B `payload`）

```text
0000: 10 97 01 00 04 4D 51 54 54 04 CE 00 3C 00 18 65  |.....MQTT...<..e|
0010: 73 70 33 32 5F 72 69 64 5F 64 65 74 65 63 74 6F  |sp32_rid_detecto|
0020: 72 3A 31 30 30 30 31 00 29 73 79 73 2F 65 73 70  |r:10001.)sys/esp|
0030: 33 32 5F 72 69 64 5F 64 65 74 65 63 74 6F 72 2F  |32_rid_detector/|
0040: 31 30 30 30 31 2F 74 68 69 6E 67 2F 73 74 61 74  |10001/thing/stat|
0050: 75 73 00 22 7B 22 6F 6E 6C 69 6E 65 22 3A 20 66  |us."{"online": f|
0060: 61 6C 73 65 2C 20 22 72 65 61 73 6F 6E 22 3A 20  |alse, "reason": |
0070: 22 6C 77 74 22 7D 00 18 65 73 70 33 32 5F 72 69  |"lwt"}..esp32_ri|
0080: 64 5F 64 65 74 65 63 74 6F 72 26 31 30 30 30 31  |d_detector&10001|
0090: 00 08 31 32 33 34 35 36 37 38                    |..12345678|
```

前 13 字节解析：

- `10`：报文类型 `CONNECT`（`1 << 4`）
- `97 01`：剩余长度 `151`
- `00 04 4D 51 54 54`：协议名 `"MQTT"`
- `04`：协议级别 MQTT 3.1.1
- `CE`：连接标志（User + Pass + WillQoS1 + WillFlag + CleanSession）
- `00 3C`：`keepalive = 60` 秒

---

## 5. 服务端响应 `CONNACK` 格式与返回码

VerneMQ 处理连接后返回固定 4 字节 `CONNACK`：

```text
+-------------+-------------+-------------------+-------------------+
| first       | rem_len     | body[0]           | body[1] (返回码)   |
+-------------+-------------+-------------------+-------------------+
| 0x20        | 0x02        | Acknowledge Flags | Return Code       |
| CONNACK(2)  | 剩余 2 字节  | bit0=SessionPres  | 0=成功, 其他=拒绝 |
+-------------+-------------+-------------------+-------------------+
```

常见返回码 `body[1]` 含义：

| `body[1]` | 含义 | 常见原因 |
|---:|---|---|
| `0` | Connection Accepted | 鉴权通过，连接建立 |
| `1` | Unacceptable protocol version | 协议级别不是 `4`（3.1.1） |
| `2` | Identifier rejected | `client_id` 不合法 |
| `3` | Server unavailable | Broker 服务不可用 |
| `4` | Bad user name or password | 用户名/密码格式错误 |
| `5` | Not authorized | 后端 Webhook 鉴权拒绝（设备未注册、禁用、租户停用或密钥不匹配） |

---

## 6. VerneMQ 鉴权 Webhook 映射

VerneMQ 收到 `CONNECT` 并解出 `payload` 后，会调用后端 `/internal/mqtt/auth/register`（见 [MqttWebhookController.java](../../iot-backend/src/main/java/com/iot/platform/mqtt/MqttWebhookController.java#L47-L73)），请求 JSON 中的核心鉴权字段对应如下：

```json
{
  "client_id": "esp32_rid_detector:10001",
  "username": "esp32_rid_detector&10001",
  "password": "12345678"
}
```

后端收到后按 `&` 将 `username` 拆分为 `product_key`（`esp32_rid_detector`）和 `device_key`（`10001`），再查询 `iot_devices` 与 `iot_tenants` 校验 `device_secret`、设备启用状态及租户状态。

---

## 7. 开发注意事项

1. **使用现成 MQTT 库时无需手动封包**：在 ESP-IDF（`esp_mqtt_client`）、`paho-mqtt`、`libmosquitto` 或 HiveMQ Client 中，只需配置 `client_id`、`username`、`password` 和遗嘱字段，协议库会自动生成上述二进制帧。
2. **必须按 UTF-8 字节数计长**：如果字段包含非 ASCII 字符，2 字节长度头必须填写 `UTF-8` 编码后的字节数。
3. **`flags` 与 `payload` 必须严格对应**：`flags` 置位了哪个标志，`payload` 就必须按 `client_id -> will_topic -> will_payload -> username -> password` 顺序出现对应字段，否则 Broker 会解析错位并断开连接。
