# IoT Platform — 云边协同多租户物联网平台

基于 **Java 17 (Spring Boot 3.3) + VerneMQ (Apache 2.0) + PostgreSQL (TimescaleDB + PostGIS) + Redis** 构建的云边协同 IoT 底座，**协议编解码下沉至边缘计算网关 (`edge-gateway`)，云端只认唯一标准物模型协议**。

## 总体架构

```text
[现场局域网]                                              [云端平台]
ESP32 侦测站 (TCP 8888/8889) ──► [edge-gateway 边缘网关] ══► VerneMQ ──► iot-backend (云端)
                                 • 南向驱动 & 协议解码                    • 多租户 / 项目空间
                                 • GPS/新旧国标RID清洗                    • 产品 / 物模型(TSL)校验
                                 • 8889串行锁控制                         • 网关-子设备代理鉴权
                                 • 北向标准物模型代理上云                 • 设备影子 & 通用时序库
                                                                          • 通用规则转发 (Webhook/Redis Stream)
```

## 目录结构

| 目录 / 文件 | 说明 | 关键入口 / 文档 |
| :--- | :--- | :--- |
| `iot-backend/` | **云端平台后端**（Spring Boot 3.3，独立 Maven 工程）：100% 业务无关的通用 IoT 底座，对外开放 `/api/v1/**` REST 接口 | [iot-backend/pom.xml](iot-backend/pom.xml) · [iot-backend/Dockerfile](iot-backend/Dockerfile) |
| `edge-gateway/` | **边缘计算网关**（独立轻量 Java 进程，独立 Maven 工程）：内置南向驱动与协议编解码器，将硬件私有协议就地解码为云端标准物模型 | [edge-gateway/pom.xml](edge-gateway/pom.xml) · [edge-gateway/Dockerfile](edge-gateway/Dockerfile) |
| `iot-console/` | **管理控制台前端**（React + TypeScript + Vite + Nginx） | [iot-console/package.json](iot-console/package.json) · [iot-console/nginx.conf](iot-console/nginx.conf) |
| `simulators/` | **设备与硬件模拟器**（Python 零依赖脚本 & C 语言 ESP-IDF/TCP 模拟器） | [simulators/README.md](simulators/README.md) |
| `deploy/` | **中间件与部署参考配置**（VerneMQ 鉴权与回调配置模板） | [deploy/vernemq/vernemq.conf](deploy/vernemq/vernemq.conf) |
| `docs/api/` | **对外开放接入文档**（面向下游业务系统：REST API、Redis 影子、Redis Stream 订阅） | [开放接入文档](docs/api/open-api-integration.md) · [Redis Stream 订阅指南](docs/api/redis-stream-event-subscription.md) |
| `docs/protocol/` | **设备与网关协议文档**（标准物模型 TSL 规范、MQTT CONNECT 报文格式） | [ESP32 TSL 规范](docs/protocol/esp32-rid-tsl-spec.md) · [MQTT 握手格式](docs/protocol/mqtt-connect-payload.md) |
| `docs/design/` | **架构设计与交互原型**（HTML 原型与架构 PRD） | `docs/design/*.html` |
| `docs/plan/` | **交付计划与阶段文档**（里程碑计划、周报与压缩归档） | `docs/plan/` |
| `docker-compose.yml` | **容器编排配置**（VerneMQ + TimescaleDB/PostGIS + Redis + `iot-backend` + `iot-console`） | [docker-compose.yml](docker-compose.yml) |

## MQTT 连接配置

| 部署方式 | 后端连接 VerneMQ | VerneMQ 调用后端 Webhook |
|---|---|---|
| 本地 Compose，后端也在容器内 | `vernemq:1883` | `http://iot-backend:8080/internal/mqtt/` |
| 本机 IDE 启动后端，VerneMQ 在 Compose 内 | `localhost:51883` | 启动 VerneMQ 时设置 `WEBHOOK_BASE_URL=http://host.docker.internal:8080` |
| 服务器宿主机运行 VerneMQ，后端在 Kiri 内 | `192.168.26.101:51883` | `http://127.0.0.1:18080/internal/mqtt/` |

本地 Compose 将宿主机的 `51883` 映射到 broker 容器内的 `1883`。本机运行的网关和 MQTT 模拟器默认连接 `127.0.0.1:51883`，不会访问服务器。

在现有 Kiri 项目的后端服务中设置 `IOT_MQTT_HOST=192.168.26.101` 和 `IOT_MQTT_PORT=51883`，并保留 `127.0.0.1:18080:8080` 的端口映射供宿主机回调。宿主机的登录、发布、订阅及离线回调见 [VerneMQ 配置参考](deploy/vernemq/vernemq.conf)。设备使用平台注册的设备身份和密钥，匿名登录保持关闭。

## 本地独立构建

`iot-backend` 与 `edge-gateway` 为两个完全独立的 Maven 工程，支持分别构建与 Docker 打包：

```bash
# 构建云端后端
cd iot-backend && mvn package -DskipTests

# 构建边缘网关
cd edge-gateway && mvn package -DskipTests
```

## 全链路联调步骤

### 1. 启动云端平台（VerneMQ + TimescaleDB/PostGIS + Redis + 云端后端 + 控制台）
```bash
# 如之前启过旧版容器，先清理旧卷：docker compose down -v
WEBHOOK_BASE_URL=http://iot-backend:8080 docker compose --profile app up -d --build
```
> 后端启动时由 **Flyway** 自动执行 `iot-backend/src/main/resources/db/migration/V1..V11` 完成建表与演示数据初始化：
> - 租户 `tenant_demo` / 项目空间 `proj_low_altitude`
> - 边缘网关 `edge_gateway_box:gw-site-01`（密钥 `gw_secret_123`）
> - 挂载在该网关下的 ESP32 子设备 `esp32_rid_detector:866123456789012`

### 2. 启动 ESP32 硬件模拟器（模拟现场 TCP 8888/8889）
```bash
python3 simulators/python/esp32_tcp_simulator.py --sn 866123456789012
```

### 3. 启动边缘计算网关（边缘解码 + 代理上云）
```bash
cd edge-gateway
mvn package -DskipTests
java -jar target/edge-gateway-0.1.0-SNAPSHOT.jar
```

### 4. 云端 API 验证（穿透边缘网关远程控制 ESP32 8889）
```bash
# 查询边缘网关下的子设备及最新影子
curl -H "X-Api-Key: ak_low_altitude_demo_2026" \
  http://localhost:8080/api/v1/gateways/edge_gateway_box/gw-site-01/sub-devices

# 云端下发标准物模型服务 -> VerneMQ -> edge-gateway -> ESP32 TCP 8889 -> 回执返回云端
curl -X POST http://localhost:8080/api/v1/products/esp32_rid_detector/devices/866123456789012/services/set_gps \
  -H "Content-Type: application/json" \
  -H "X-Api-Key: ak_low_altitude_demo_2026" \
  -H "X-Project-Id: proj_low_altitude" \
  -d '{"interval_ms": 10000}'

# 为外部业务系统动态创建 Webhook 数据转发规则（不写死任何具体业务）
curl -X POST http://localhost:8080/api/v1/rules \
  -H "Content-Type: application/json" \
  -H "X-Api-Key: ak_low_altitude_demo_2026" \
  -H "X-Project-Id: proj_low_altitude" \
  -d '{
    "rule_id": "rule_webhook_biz",
    "name": "推送事件至外部业务系统",
    "product_key": "esp32_rid_detector",
    "message_type": "EVENT",
    "event_id": "*",
    "target_type": "WEBHOOK",
    "target_config": {"url": "http://biz-app:9000/iot/callback"}
  }'
```
