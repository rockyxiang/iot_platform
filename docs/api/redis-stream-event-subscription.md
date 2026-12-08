# IoT 平台 Redis Stream 事件订阅与接收指南

> 适用对象：低空安防等下游业务系统开发者  
> 关联平台项目：`iot-platform`（`DataForwardService` / `ThingEngineService`）  
> 默认 Redis 地址：`{host}:6379`（DB `0`，无默认密码；生产环境请按实际部署配置）

---

## 1. 概述与接入架构

`iot-platform` 通过 **Redis Stream（`XADD` + Consumer Group `XREADGROUP`）** 向外发布设备实时消息，**而非 Redis Pub/Sub（`PUBLISH` / `SUBSCRIBE`）**。

采用 Redis Stream 的核心原因：
- **消息持久化**：消费者短时重启或网络抖动期间，消息保留在 Stream 中不会丢失。
- **消费者组负载均衡**：同一业务系统的多个实例加入同一个 Consumer Group，可自动分摊消费、避免重复处理。
- **ACK 确认机制**：支持消费失败后的 Pending 列表排查与重新认领（`XPENDING` / `XAUTOCLAIM`）。

### 数据流转链路

```text
ESP32 / 设备 / edge-gateway
        │  (MQTT 上报属性 / 事件 / 状态)
        ▼
     VerneMQ
        │  (共享订阅: sys/+/+/thing/#)
        ▼
   iot-platform
   ├─ ThingEngineService (解码并校验设备、写库与 Redis 影子、发布 ThingEventBroadcast)
   └─ DataForwardService (@Async @EventListener 匹配 iot_forward_rules)
        │  (target_type = REDIS_STREAM -> XADD)
        ▼
  Redis Stream (iot:stream:{tenantId}:{projectId})
        │  (XREADGROUP + XACK)
        ▼
 下游业务系统 Consumer Group
```

---

## 2. 前置条件：转发规则配置（`iot_forward_rules`）

`DataForwardService` 只会在命中已启用的转发规则时向 Redis Stream 写入消息。

### 2.1 内置默认规则

系统首次启动通过 Flyway（`V3__seed_demo_data.sql`）自动初始化一条演示规则 `rule_demo_stream`：

| 字段 | 默认值 | 说明 |
| :--- | :--- | :--- |
| `rule_id` | `rule_demo_stream` | 规则唯一标识 |
| `tenant_id` | `tenant_demo` | 所属租户 |
| `project_id` | `proj_low_altitude` | 所属项目空间（`NULL` 表示匹配租户下全部项目） |
| `product_key` | `*` | 产品过滤，`*` 表示全部产品 |
| `message_type` | `EVENT` | 消息大类（默认**仅转发 `EVENT`**，不含 `STATUS` 与 `PROPERTY`） |
| `event_id` | `*` | 事件 ID 过滤，`*` 表示全部事件 |
| `target_type` | `REDIS_STREAM` | 目标类型，支持 `REDIS_STREAM` / `WEBHOOK` |
| `target_config` | `{"stream_key":"iot:stream:tenant_demo:proj_low_altitude"}` | 目标 Stream Key |
| `enabled` | `TRUE` | 是否启用 |

### 2.2 规则匹配逻辑

`DataForwardService.findMatchingRules` 每次收到设备消息时按以下条件匹配规则：
- `tenant_id = ?`
- `enabled = TRUE`
- `project_id IS NULL OR project_id = ?`
- `product_key = '*' OR product_key = ?`
- `message_type = '*' OR message_type = ?`（取值为 `EVENT` / `PROPERTY` / `STATUS`）
- `event_id = '*' OR event_id = ?`（非事件消息时 `event_id` 固定按 `*` 匹配）

### 2.3 通过 REST API 管理规则

以下接口需携带 `X-Api-Key`（或控制台 `Authorization: Bearer <token>`），写操作需角色具备 `rule:manage` 权限：

- **查询规则列表**：`GET /api/v1/rules`
- **创建规则**：`POST /api/v1/rules`
- **删除规则**：`DELETE /api/v1/rules/{ruleId}`

> 若业务系统除了 `EVENT` 外，还需要通过同一个 Redis Stream 接收设备上下线（`STATUS`）或属性上报（`PROPERTY`），请创建 `message_type: "*"`（或分别指定 `STATUS` / `PROPERTY`）的规则。

```bash
curl -X POST http://localhost:8080/api/v1/rules \
  -H "Content-Type: application/json" \
  -H "X-Api-Key: ak_low_altitude_demo_2026" \
  -H "X-Project-Id: proj_low_altitude" \
  -d '{
    "rule_id": "rule_all_to_stream",
    "project_id": "proj_low_altitude",
    "name": "转发全部消息(EVENT/STATUS/PROPERTY)到Redis Stream",
    "product_key": "esp32_rid_detector",
    "message_type": "*",
    "event_id": "*",
    "target_type": "REDIS_STREAM",
    "target_config": {
      "stream_key": "iot:stream:tenant_demo:proj_low_altitude"
    }
  }'
```

---

## 3. Stream Key 与消息格式

### 3.1 Stream Key 与 Entry ID

- **Stream Key**：由转发规则 `target_config.stream_key` 指定，平台约定命名格式为：
  ```text
  iot:stream:{tenantId}:{projectId}
  ```
  演示环境默认值：`iot:stream:tenant_demo:proj_low_altitude`
- **Stream Entry ID**：由 Redis 在 `XADD` 时自动生成，格式为 `<毫秒级Unix时间戳>-<序号>`（如 `1796141056705-0`）。

### 3.2 每条 Stream Entry 的顶层 4 个 Field

`DataForwardService` 写入每条 Stream 记录时固定包含以下 4 个字符串字段：

| Field | 类型 | 说明 | 示例 |
| :--- | :---: | :--- | :--- |
| `type` | `string` | 消息大类：`EVENT` / `PROPERTY` / `STATUS` | `EVENT` |
| `product_key` | `string` | 产品标识 | `esp32_rid_detector` |
| `device_key` | `string` | 设备标识 | `866123456789012` |
| `payload` | `string` | 完整信封 JSON 字符串（需消费端反序列化） | `{"tenant_id":"tenant_demo",...}` |

### 3.3 `payload` 信封结构与三类消息示例

#### (1) 事件类（`type = "EVENT"`，默认开启）

通用顶层字段：`tenant_id`、`project_id`、`product_key`、`device_key`、`type`、`event_id`、`level`、`ts`、`params`。

**示例 A：`rid_detected`（无人机 Remote ID 侦测事件，`level: "INFO"`）**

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
    "gcs": {
      "type": "地面控制站",
      "longitude": 113.8762366,
      "latitude": 22.7441417,
      "altitude": 49.5
    },
    "drone": {
      "longitude": 113.8775335,
      "latitude": 22.7364902,
      "track_angle": 0.0,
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
    "timestamp_ms": 1796141056696,
    "timestamp_accuracy": 1
  }
}
```

**示例 B：`device_fault`（终端硬件异常事件，`level: "ERROR"`）**

```json
{
  "tenant_id": "tenant_demo",
  "project_id": "proj_low_altitude",
  "product_key": "esp32_rid_detector",
  "device_key": "866123456789012",
  "type": "EVENT",
  "event_id": "device_fault",
  "level": "ERROR",
  "ts": "2026-12-01T16:05:12.100Z",
  "params": {
    "module": "gps",
    "code": "GPS_ANTENNA_OPEN",
    "message": "GPS天线开路"
  }
}
```

**示例 C：`ota_progress`（固件升级进度事件，`level: "INFO"` 或 `"ERROR"`）**

```json
{
  "tenant_id": "tenant_demo",
  "project_id": "proj_low_altitude",
  "product_key": "esp32_rid_detector",
  "device_key": "866123456789012",
  "type": "EVENT",
  "event_id": "ota_progress",
  "level": "INFO",
  "ts": "2026-12-01T16:06:00.512Z",
  "params": {
    "task_id": "ota_001",
    "target_version": "1.3.0",
    "stage": "downloading",
    "progress": 60,
    "err_msg": ""
  }
}
```

#### (2) 上下线状态类（`type = "STATUS"`，需在规则中配置 `STATUS` 或 `*`）

通用字段：`tenant_id`、`project_id`、`product_key`、`device_key`、`type`、`ts`、`online`、`reason`。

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

> **网关级联下线说明**：当边缘网关（`node_type = "GATEWAY"`）离线时，`ThingEngineService.handleOffline` 会自动为其名下所有启用的子设备各触发一条离线 `STATUS` 消息，此时 `reason` 为 `"gateway_offline:{gatewayDeviceKey}"`（例如 `"gateway_offline:gw-site-01"`）。

#### (3) 属性上报类（`type = "PROPERTY"`，需在规则中配置 `PROPERTY` 或 `*`）

通用字段：`tenant_id`、`project_id`、`product_key`、`device_key`、`type`、`ts`、`params`。

```json
{
  "tenant_id": "tenant_demo",
  "project_id": "proj_low_altitude",
  "product_key": "esp32_rid_detector",
  "device_key": "866123456789012",
  "type": "PROPERTY",
  "ts": "2026-12-01T16:04:16.708Z",
  "params": {
    "gps": {
      "lat": 22.7499338,
      "lon": 113.8866923,
      "alt_m": 86.0,
      "fixq": 1
    }
  }
}
```

### 3.4 时间字段说明（接收时间 vs 业务/设备时间）

消费端处理时间排序、延迟统计与落库时，请注意区分以下 4 个时间字段，避免混用：

| 字段 / 位置 | 语义说明 | 格式 / 单位 | 注意事项 |
| :--- | :--- | :--- | :--- |
| Stream Entry ID 前缀（如 `1796141056705-0` 中的 `1796141056705`） | Redis 执行 `XADD` 写入 Stream 的服务器时间 | 13 位毫秒级 Unix 时间戳 | 仅表示入队时间 |
| `payload.ts` | 云端接收并解码报文时生成的时间（`Instant.now().toString()`） | UTC ISO-8601 字符串（纳秒/毫秒精度，末尾带 `Z`） | **推荐作为"云端接收事件时间"**；消费端需注意将 UTC 转为业务时区（如 `Asia/Shanghai`） |
| `params.timestamp_ms` | 无人机 Remote ID 载荷中的时间字段 | 数值（非固定统一单位/基准） | 跨新旧国标（`GB 46750-2025` / `GB 42590-2023`）语义不统一，**不可直接混合排序** |
| `params.capture_time_ms` | 侦测设备开机后的 `millis()` 相对运行时间 | 毫秒整数 | 设备重启归零，约 49.7 天回绕，**不是 Unix 时间戳** |

---

## 4. 消费端接入与调试指南

### 4.1 Redis CLI 快速验证

```bash
# 1. 创建消费者组（仅初始化执行一次；MKSTREAM 会在流不存在时自动创建空流）
#    "0" 表示从头消费已有历史消息；若只想消费创建后的新消息，将 "0" 改为 "$"
XGROUP CREATE iot:stream:tenant_demo:proj_low_altitude biz_consumer_group 0 MKSTREAM

# 2. 阻塞拉取未分配的新消息（> 表示读取从未投递给组内任何消费者的新消息）
XREADGROUP GROUP biz_consumer_group worker-1 COUNT 50 BLOCK 2000 STREAMS iot:stream:tenant_demo:proj_low_altitude >

# 3. 业务处理成功后提交 ACK 确认
XACK iot:stream:tenant_demo:proj_low_altitude biz_consumer_group 1796141056705-0
```

**常用排查命令**：

```bash
# 查看当前 Stream 总长度
XLEN iot:stream:tenant_demo:proj_low_altitude

# 查看消费者组状态（lag、pending 数、last-delivered-id）
XINFO GROUPS iot:stream:tenant_demo:proj_low_altitude

# 查看已投递但尚未 XACK 的消息摘要
XPENDING iot:stream:tenant_demo:proj_low_altitude biz_consumer_group

# 查看最近 5 条消息（不走消费者组，纯只读排查）
XREVRANGE iot:stream:tenant_demo:proj_low_altitude + - COUNT 5

# 认领超时未 ACK（例如空闲超过 60000ms）的 Pending 消息给 worker-2 重试
XAUTOCLAIM iot:stream:tenant_demo:proj_low_altitude biz_consumer_group worker-2 60000 0-0 COUNT 20
```

### 4.2 多语言消费代码示例

所有生产消费端都应遵循相同的核心流程：
1. 启动时幂等创建 Consumer Group（捕获 `BUSYGROUP` 异常忽略）；
2. 循环阻塞调用 `XREADGROUP ... >` 拉取消息；
3. 反序列化 `payload` JSON，按 `type`（与 `event_id`）分发业务逻辑；
4. 仅在业务处理成功后调用 `XACK`。

#### (1) Python（`redis-py`）

```python
import json
import redis
from redis.exceptions import ResponseError

STREAM_KEY = "iot:stream:tenant_demo:proj_low_altitude"
GROUP_NAME = "biz_consumer_group"
CONSUMER_NAME = "worker-py-1"

client = redis.Redis(host="127.0.0.1", port=6379, db=0, decode_responses=True)

# 1. 初始化消费者组（已存在则忽略 BUSYGROUP）
try:
    client.xgroup_create(STREAM_KEY, GROUP_NAME, id="0", mkstream=True)
except ResponseError as exc:
    if "BUSYGROUP" not in str(exc):
        raise


def handle_message(entry_id: str, fields: dict) -> None:
    msg_type = fields.get("type")
    envelope = json.loads(fields["payload"])

    if msg_type == "EVENT":
        event_id = envelope.get("event_id")
        ts = envelope.get("ts")
        params = envelope.get("params", {})
        print(f"[EVENT] id={entry_id} event_id={event_id} device={envelope.get('device_key')} ts={ts}")
        if event_id == "rid_detected":
            # TODO: 处理无人机 RID 侦测数据（params["serial_number"], params["drone"] 等）
            pass
    elif msg_type == "STATUS":
        print(f"[STATUS] id={entry_id} device={envelope.get('device_key')} online={envelope.get('online')} reason={envelope.get('reason')}")
    elif msg_type == "PROPERTY":
        print(f"[PROPERTY] id={entry_id} device={envelope.get('device_key')} params={envelope.get('params')}")


# 2. 阻塞读取并 ACK
while True:
    resp = client.xreadgroup(
        groupname=GROUP_NAME,
        consumername=CONSUMER_NAME,
        streams={STREAM_KEY: ">"},
        count=50,
        block=2000,
    )
    if not resp:
        continue

    for _stream, entries in resp:
        for entry_id, fields in entries:
            try:
                handle_message(entry_id, fields)
                client.xack(STREAM_KEY, GROUP_NAME, entry_id)
            except Exception as err:
                # 不执行 XACK，保留在 PEL 中供后续 XAUTOCLAIM 补偿重试
                print(f"处理失败 entry_id={entry_id}: {err}")
```

#### (2) Java（Spring Boot / `StringRedisTemplate`）

```java
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.data.redis.connection.stream.*;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import java.time.Duration;
import java.util.List;
import java.util.Map;

@Component
public class IotStreamConsumer {

    private static final String STREAM_KEY = "iot:stream:tenant_demo:proj_low_altitude";
    private static final String GROUP_NAME = "biz_consumer_group";
    private static final String CONSUMER_NAME = "worker-java-1";

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public IotStreamConsumer(StringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    @PostConstruct
    public void initGroup() {
        try {
            // 若流不存在，先写入占位或通过 Lettuce 原生 MKSTREAM 创建组
            if (Boolean.FALSE.equals(redisTemplate.hasKey(STREAM_KEY))) {
                RecordId initId = redisTemplate.opsForStream()
                        .add(StreamRecords.string(Map.of("type", "_INIT")).withStreamKey(STREAM_KEY));
                redisTemplate.opsForStream().createGroup(STREAM_KEY, ReadOffset.from("0-0"), GROUP_NAME);
                if (initId != null) {
                    redisTemplate.opsForStream().delete(STREAM_KEY, initId);
                }
            } else {
                redisTemplate.opsForStream().createGroup(STREAM_KEY, ReadOffset.from("0-0"), GROUP_NAME);
            }
        } catch (Exception e) {
            // 已存在消费者组时忽略 BUSYGROUP
            if (e.getMessage() == null || !e.getMessage().contains("BUSYGROUP")) {
                throw e;
            }
        }
    }

    @Scheduled(fixedDelay = 200)
    public void poll() {
        List<MapRecord<String, Object, Object>> records = redisTemplate.opsForStream().read(
                Consumer.from(GROUP_NAME, CONSUMER_NAME),
                StreamReadOptions.empty().count(50).block(Duration.ofSeconds(2)),
                StreamOffset.create(STREAM_KEY, ReadOffset.lastConsumed())
        );
        if (records == null || records.isEmpty()) {
            return;
        }

        for (MapRecord<String, Object, Object> record : records) {
            try {
                Map<Object, Object> value = record.getValue();
                Object payloadObj = value.get("payload");
                if (payloadObj == null) {
                    redisTemplate.opsForStream().acknowledge(STREAM_KEY, GROUP_NAME, record.getId());
                    continue;
                }
                JsonNode envelope = objectMapper.readTree(payloadObj.toString());
                String type = envelope.path("type").asText("");
                String eventId = envelope.path("event_id").asText("");
                String ts = envelope.path("ts").asText("");

                switch (type) {
                    case "EVENT" -> handleEvent(eventId, ts, envelope);
                    case "STATUS" -> handleStatus(ts, envelope);
                    case "PROPERTY" -> handleProperty(ts, envelope);
                    default -> { /* ignore */ }
                }
                redisTemplate.opsForStream().acknowledge(STREAM_KEY, GROUP_NAME, record.getId());
            } catch (Exception ex) {
                // 处理失败不 ACK，留待 XPENDING / XAUTOCLAIM 重试
            }
        }
    }

    private void handleEvent(String eventId, String ts, JsonNode envelope) {
        // TODO: 业务分发，如 rid_detected / device_fault / ota_progress
    }

    private void handleStatus(String ts, JsonNode envelope) {
        // TODO: 更新业务侧设备在线状态
    }

    private void handleProperty(String ts, JsonNode envelope) {
        // TODO: 处理设备属性上报
    }
}
```

#### (3) Go（`github.com/redis/go-redis/v9`）

```go
package main

import (
	"context"
	"encoding/json"
	"fmt"
	"strings"
	"time"

	"github.com/redis/go-redis/v9"
)

const (
	streamKey    = "iot:stream:tenant_demo:proj_low_altitude"
	groupName    = "biz_consumer_group"
	consumerName = "worker-go-1"
)

type Envelope struct {
	TenantID   string         `json:"tenant_id"`
	ProjectID  string         `json:"project_id"`
	ProductKey string         `json:"product_key"`
	DeviceKey  string         `json:"device_key"`
	Type       string         `json:"type"`
	EventID    string         `json:"event_id,omitempty"`
	Level      string         `json:"level,omitempty"`
	Ts         string         `json:"ts"`
	Online     *bool          `json:"online,omitempty"`
	Reason     string         `json:"reason,omitempty"`
	Params     map[string]any `json:"params,omitempty"`
}

func main() {
	ctx := context.Background()
	rdb := redis.NewClient(&redis.Options{Addr: "127.0.0.1:6379", DB: 0})

	// 1. 创建消费者组（忽略 BUSYGROUP）
	if err := rdb.XGroupCreateMkStream(ctx, streamKey, groupName, "0").Err(); err != nil {
		if !strings.Contains(err.Error(), "BUSYGROUP") {
			panic(err)
		}
	}

	// 2. 循环阻塞读取并 ACK
	for {
		streams, err := rdb.XReadGroup(ctx, &redis.XReadGroupArgs{
			Group:    groupName,
			Consumer: consumerName,
			Streams:  []string{streamKey, ">"},
			Count:    50,
			Block:    2 * time.Second,
		}).Result()
		if err == redis.Nil {
			continue
		}
		if err != nil {
			fmt.Printf("xreadgroup error: %v\n", err)
			time.Sleep(time.Second)
			continue
		}

		for _, st := range streams {
			for _, msg := range st.Messages {
				rawPayload, ok := msg.Values["payload"].(string)
				if !ok {
					_ = rdb.XAck(ctx, streamKey, groupName, msg.ID).Err()
					continue
				}

				var env Envelope
				if err := json.Unmarshal([]byte(rawPayload), &env); err != nil {
					fmt.Printf("unmarshal error id=%s: %v\n", msg.ID, err)
					continue
				}

				if err := processEnvelope(msg.ID, &env); err != nil {
					fmt.Printf("process error id=%s: %v\n", msg.ID, err)
					continue
				}
				_ = rdb.XAck(ctx, streamKey, groupName, msg.ID).Err()
			}
		}
	}
}

func processEnvelope(entryID string, env *Envelope) error {
	switch env.Type {
	case "EVENT":
		fmt.Printf("[EVENT] id=%s event_id=%s device=%s ts=%s\n", entryID, env.EventID, env.DeviceKey, env.Ts)
	case "STATUS":
		fmt.Printf("[STATUS] id=%s device=%s online=%v reason=%s\n", entryID, env.DeviceKey, env.Online, env.Reason)
	case "PROPERTY":
		fmt.Printf("[PROPERTY] id=%s device=%s ts=%s\n", entryID, env.DeviceKey, env.Ts)
	}
	return nil
}
```

---

## 5. 生产可靠性与运维建议

1. **至少一次投递（At-least-once）与消费幂等**
   - 消费者在 `XREADGROUP` 成功但 `XACK` 之前崩溃，消息会留在 Pending 队列（PEL）中并被重新认领投递。
   - 建议下游业务结合 `entry_id`（或 `device_key + ts + event_id`）做幂等去重，避免重复告警或重复写库。
2. **Pending 消息恢复策略（PEL 补偿）**
   - 建议消费进程额外启动一个定时恢复任务：通过 `XAUTOCLAIM` 认领空闲超过阈值（例如 60s）的 Pending 消息重新处理。
   - 若某条消息多次重试仍反序列化或处理失败，记录告警日志并转存死信队列后再执行 `XACK`，避免长期阻塞 `XPENDING`。
3. **Stream 内存裁剪（重要）**
   - 当前平台 `DataForwardService` 写入 Stream 时直接执行 `XADD`，**未自动指定 `MAXLEN` 上限**。
   - 长期运行场景下，建议由运维侧定期执行近似裁剪命令，防止 Redis 内存持续膨胀：
     ```bash
     # 近似保留最近 100,000 条记录（~ 表示近似裁剪，性能最优）
     XTRIM iot:stream:tenant_demo:proj_low_altitude MAXLEN ~ 100000
     ```
4. **历史事件与设备最新状态兜底**
   - **历史事件补查**：若超过 Stream 保留窗口或需按条件回溯历史事件，可调用 REST 接口：
     `GET /api/v1/events?eventId=rid_detected&level=INFO&limit=50`
   - **设备最新影子**：属性上报后会合并写入 Redis Key `iot:shadow:{tenantId}:{productKey}:{deviceKey}`（`STRING` JSON，TTL **600 秒**）；若缓存过期返回 `nil`，降级调用 `GET /api/v1/devices/{productKey}/{deviceKey}/shadow` 读取 PostgreSQL 中的持久化影子与 `online_status`。

---

## 6. 常见问题排查（FAQ）

1. **为什么使用 Redis `SUBSCRIBE` 监听不到任何消息？**
   - `iot-platform` 使用的是 **Redis Stream**（`XADD`），而不是 Pub/Sub（`PUBLISH`）。请改用 `XGROUP CREATE` + `XREADGROUP` + `XACK`。
2. **为什么默认只收到 `EVENT`，收不到设备上下线 `STATUS` 或属性 `PROPERTY`？**
   - 内置默认规则 `rule_demo_stream` 的 `message_type` 为 `EVENT`。如需接收 `STATUS` 或 `PROPERTY`，请通过 `POST /api/v1/rules` 新增 `message_type` 为 `"*"`（或 `"STATUS"` / `"PROPERTY"`）的 `REDIS_STREAM` 转发规则。
3. **初始化消费组时报错 `BUSYGROUP Consumer Group name already exists`？**
   - 属于正常现象，说明消费者组此前已创建，代码侧捕获该错误并忽略即可继续 `XREADGROUP`。
4. **收不到消息的排查清单**
   - ① 调用 `GET /api/v1/rules` 确认存在 `enabled = true`、`target_type = REDIS_STREAM` 且 `project_id` / `product_key` / `message_type` 匹配的规则。
   - ② 在 Redis 执行 `XLEN <streamKey>` 和 `XREVRANGE <streamKey> + - COUNT 5`，确认云端是否已成功写入 Stream。
   - ③ 执行 `XINFO GROUPS <streamKey>` 与 `XPENDING <streamKey> <group>`，确认消息是否已被其他消费实例读走但未 `XACK`，或消费起点是否错用了 `$` 导致跳过历史消息。
   - ④ 检查 `iot-platform` 后端日志中是否有 `Forward rule=... execution error` 异常。
