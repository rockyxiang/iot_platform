package com.iot.platform.thing.engine;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.iot.platform.codec.StandardTslCodec;
import com.iot.platform.config.MqttProperties;
import com.iot.platform.mqtt.MqttBridgeService;
import com.iot.platform.thing.model.ThingMessage;
import com.iot.platform.thing.model.ThingModel;
import com.iot.platform.thing.model.ThingModelValidator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Lazy;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 云端物模型核心引擎（只处理标准物模型协议，私有协议解码已在边缘网关完成）
 */
@Service
public class ThingEngineService {

    private static final Logger log = LoggerFactory.getLogger(ThingEngineService.class);

    private final JdbcTemplate jdbcTemplate;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final StandardTslCodec standardCodec;
    private final ThingModelValidator tslValidator;
    private final ApplicationEventPublisher eventPublisher;
    private final MqttBridgeService mqttBridgeService;
    private final MqttProperties mqttProperties;

    private final ConcurrentHashMap<String, CompletableFuture<ThingMessage.ServiceReply>> pendingInvokes =
            new ConcurrentHashMap<>();

    public ThingEngineService(
            JdbcTemplate jdbcTemplate,
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            StandardTslCodec standardCodec,
            ThingModelValidator tslValidator,
            ApplicationEventPublisher eventPublisher,
            @Lazy MqttBridgeService mqttBridgeService,
            MqttProperties mqttProperties
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.standardCodec = standardCodec;
        this.tslValidator = tslValidator;
        this.eventPublisher = eventPublisher;
        this.mqttBridgeService = mqttBridgeService;
        this.mqttProperties = mqttProperties;
    }

    public void ingestUpstream(String productKey, String deviceKey, String topic, byte[] payload) {
        ThingMessage.DeviceContext ctx = loadDeviceContext(productKey, deviceKey);
        if (ctx == null) {
            log.warn("Dropped message for unregistered/disabled device: {}:{}", productKey, deviceKey);
            return;
        }
        List<ThingMessage> messages = standardCodec.decode(topic, payload);
        for (ThingMessage msg : messages) {
            dispatchMessage(ctx, msg);
        }
    }

    public ThingMessage.ServiceReply invokeService(
            String tenantId,
            String projectId,
            String productKey,
            String deviceKey,
            String serviceId,
            Map<String, Object> params
    ) {
        ThingMessage.DeviceContext ctx = loadDeviceContextInScope(tenantId, projectId, productKey, deviceKey);
        if (ctx == null) {
            throw new IllegalArgumentException("设备不存在或无权访问: " + productKey + "/" + deviceKey);
        }

        ThingModel tsl = loadThingModel(productKey);
        tslValidator.validateServiceInputs(tsl, serviceId, params);

        String reqId = "req-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        StandardTslCodec.EncodedCommand encoded =
                standardCodec.encodeServiceInvoke(ctx.productKey(), ctx.deviceKey(), reqId, serviceId, params);

        long startMs = System.currentTimeMillis();
        jdbcTemplate.update("""
                INSERT INTO iot_service_logs (
                    req_id, tenant_id, project_id, product_key, device_key, service_id, input_params, status
                ) VALUES (?, ?, ?, ?, ?, ?, ?::jsonb, 'PENDING')
                """,
                reqId, ctx.tenantId(), ctx.projectId(), ctx.productKey(), ctx.deviceKey(),
                serviceId, toJsonSafe(params != null ? params : Map.of())
        );

        CompletableFuture<ThingMessage.ServiceReply> future = new CompletableFuture<>();
        pendingInvokes.put(reqId, future);

        try {
            mqttBridgeService.publish(encoded.topic(), encoded.payload());
            ThingMessage.ServiceReply reply = future.get(mqttProperties.getCommandTimeoutMs(), TimeUnit.MILLISECONDS);
            int latency = (int) (System.currentTimeMillis() - startMs);
            jdbcTemplate.update("""
                    UPDATE iot_service_logs
                    SET status = ?, output_result = ?::jsonb, latency_ms = ?, replied_at = NOW()
                    WHERE req_id = ?
                    """,
                    reply.ok() ? "SUCCESS" : "FAILED", toJsonSafe(reply.data()), latency, reqId
            );
            return reply;
        } catch (TimeoutException e) {
            jdbcTemplate.update(
                    "UPDATE iot_service_logs SET status = 'TIMEOUT', latency_ms = ? WHERE req_id = ?",
                    (int) (System.currentTimeMillis() - startMs), reqId
            );
            throw new IllegalStateException("设备响应超时 (" + mqttProperties.getCommandTimeoutMs() + "ms), req_id=" + reqId);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("等待设备响应被中断", e);
        } catch (Exception e) {
            throw new IllegalStateException("服务指令下发失败: " + e.getMessage(), e);
        } finally {
            pendingInvokes.remove(reqId);
        }
    }

    public void handleOnline(String productKey, String deviceKey, String reason) {
        ThingMessage.DeviceContext ctx = loadDeviceContext(productKey, deviceKey, true);
        if (ctx == null) {
            return;
        }
        dispatchMessage(ctx, new ThingMessage.StatusChange(Instant.now(), true, reason));
    }

    public void handleOffline(String productKey, String deviceKey, String reason) {
        ThingMessage.DeviceContext ctx = loadDeviceContext(productKey, deviceKey, false);
        if (ctx == null) {
            return;
        }
        handleOfflineContext(ctx, reason);
    }

    @Scheduled(fixedDelayString = "${iot.mqtt.offline-check-interval-ms:30000}")
    public int sweepStaleOnlineDevices() {
        long timeoutSec = mqttProperties.getOfflineTimeoutSeconds();
        if (timeoutSec <= 0) {
            return 0;
        }
        Timestamp cutoff = Timestamp.from(Instant.now().minusSeconds(timeoutSec));
        List<ThingMessage.DeviceContext> staleDevices = jdbcTemplate.query("""
                SELECT d.tenant_id, d.project_id, d.product_key, d.device_key, p.node_type, d.parent_device_id
                FROM iot_devices d
                JOIN iot_products p ON d.product_key = p.product_key
                WHERE d.online_status = TRUE
                  AND (d.last_seen_at IS NULL OR d.last_seen_at < ?)
                """,
                deviceContextRowMapper(),
                cutoff
        );
        int offlined = 0;
        for (ThingMessage.DeviceContext ctx : staleDevices) {
            if (handleOfflineContext(ctx, "heartbeat_timeout")) {
                offlined++;
            }
        }
        if (offlined > 0) {
            log.warn("Marked {} stale device(s) offline (no heartbeat/report for > {}s)", offlined, timeoutSec);
        }
        return offlined;
    }

    private boolean handleOfflineContext(ThingMessage.DeviceContext ctx, String reason) {
        boolean transitioned = dispatchMessage(ctx, new ThingMessage.StatusChange(Instant.now(), false, reason));

        // 若离线的是边缘网关，级联标记其名下所有子设备离线
        if ("GATEWAY".equalsIgnoreCase(ctx.nodeType())) {
            List<ThingMessage.DeviceContext> subs = loadSubDevices(ctx.deviceId(), false);
            for (ThingMessage.DeviceContext sub : subs) {
                dispatchMessage(sub, new ThingMessage.StatusChange(Instant.now(), false, "gateway_offline:" + ctx.deviceKey()));
            }
        }
        return transitioned;
    }

    private boolean dispatchMessage(ThingMessage.DeviceContext ctx, ThingMessage msg) {
        boolean shouldBroadcast = true;
        if (msg instanceof ThingMessage.PropertyPost prop) {
            handlePropertyPost(ctx, prop);
        } else if (msg instanceof ThingMessage.EventPost event) {
            handleEventPost(ctx, event);
        } else if (msg instanceof ThingMessage.ServiceReply reply) {
            handleServiceReply(reply);
        } else if (msg instanceof ThingMessage.StatusChange status) {
            shouldBroadcast = handleStatusChange(ctx, status);
        }
        if (shouldBroadcast) {
            eventPublisher.publishEvent(new ThingEventBroadcast(ctx, msg));
        }
        return shouldBroadcast;
    }

    private void handlePropertyPost(ThingMessage.DeviceContext ctx, ThingMessage.PropertyPost prop) {
        Timestamp ts = Timestamp.from(prop.timestamp());
        String patchJson = toJsonSafe(prop.properties());

        List<String> mergedShadows = jdbcTemplate.query("""
                UPDATE iot_devices
                SET shadow_reported = shadow_reported || ?::jsonb,
                    online_status = TRUE,
                    last_seen_at = ?,
                    updated_at = NOW()
                WHERE device_id = ?
                RETURNING shadow_reported::text
                """, (rs, rowNum) -> rs.getString(1), patchJson, ts, ctx.deviceId());
        touchParentGateway(ctx.parentDeviceId(), ts);
        String fullShadowJson = mergedShadows.isEmpty() ? patchJson : mergedShadows.get(0);

        for (Map.Entry<String, Object> entry : prop.properties().entrySet()) {
            String propId = entry.getKey();
            Object val = entry.getValue();
            Double numVal = (val instanceof Number n) ? n.doubleValue() : null;
            String textVal = (val instanceof String || val instanceof Boolean) ? val.toString() : null;

            jdbcTemplate.update("""
                    INSERT INTO iot_property_logs (
                        ts, tenant_id, project_id, product_key, device_key, property_id,
                        value_num, value_text, value_json
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb)
                    """,
                    ts, ctx.tenantId(), ctx.projectId(), ctx.productKey(), ctx.deviceKey(), propId,
                    numVal, textVal, toJsonSafe(val)
            );
        }

        try {
            redisTemplate.opsForValue().set(
                    "iot:shadow:" + ctx.tenantId() + ":" + ctx.deviceId(), fullShadowJson, Duration.ofMinutes(10)
            );
        } catch (Exception e) {
            log.debug("Redis shadow cache skipped: {}", e.getMessage());
        }
    }

    private void handleEventPost(ThingMessage.DeviceContext ctx, ThingMessage.EventPost event) {
        Timestamp ts = Timestamp.from(event.timestamp());
        jdbcTemplate.update(
                "UPDATE iot_devices SET online_status = TRUE, last_seen_at = ?, updated_at = NOW() WHERE device_id = ?",
                ts, ctx.deviceId()
        );
        touchParentGateway(ctx.parentDeviceId(), ts);
        jdbcTemplate.update("""
                INSERT INTO iot_event_logs (
                    ts, tenant_id, project_id, product_key, device_key, event_id, event_level, payload, raw_payload
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb)
                """,
                ts, ctx.tenantId(), ctx.projectId(), ctx.productKey(), ctx.deviceKey(),
                event.eventId(), event.level(), toJsonSafe(event.data()), event.rawPayload()
        );
    }

    private void handleServiceReply(ThingMessage.ServiceReply reply) {
        if (reply.reqId() == null || reply.reqId().isBlank()) {
            return;
        }
        CompletableFuture<ThingMessage.ServiceReply> future = pendingInvokes.remove(reply.reqId());
        if (future != null) {
            future.complete(reply);
        }
    }

    private boolean handleStatusChange(ThingMessage.DeviceContext ctx, ThingMessage.StatusChange status) {
        Timestamp ts = Timestamp.from(status.timestamp());
        if (status.online()) {
            jdbcTemplate.update(
                    "UPDATE iot_devices SET online_status = TRUE, last_seen_at = ?, updated_at = NOW() WHERE device_id = ?",
                    ts, ctx.deviceId()
            );
            touchParentGateway(ctx.parentDeviceId(), ts);
            return true;
        }
        int changed = jdbcTemplate.update(
                "UPDATE iot_devices SET online_status = FALSE, updated_at = NOW() WHERE device_id = ? AND online_status = TRUE",
                ctx.deviceId()
        );
        if (changed > 0) {
            jdbcTemplate.update("""
                    INSERT INTO iot_event_logs (
                        ts, tenant_id, project_id, product_key, device_key, event_id, event_level, payload
                    ) VALUES (?, ?, ?, ?, ?, 'device_offline', 'WARN', ?::jsonb)
                    """,
                    ts, ctx.tenantId(), ctx.projectId(), ctx.productKey(), ctx.deviceKey(),
                    toJsonSafe(Map.of("reason", status.reason()))
            );
            return true;
        }
        return false;
    }

    private void touchParentGateway(String parentDeviceId, Timestamp ts) {
        if (parentDeviceId == null || parentDeviceId.isBlank()) {
            return;
        }
        jdbcTemplate.update(
                "UPDATE iot_devices SET online_status = TRUE, last_seen_at = ?, updated_at = NOW() WHERE device_id = ? AND enabled = TRUE",
                ts, parentDeviceId
        );
    }

    private ThingMessage.DeviceContext loadDeviceContext(String productKey, String deviceKey) {
        return loadDeviceContext(productKey, deviceKey, true);
    }

    private ThingMessage.DeviceContext loadDeviceContext(String productKey, String deviceKey, boolean enabledOnly) {
        String sql = """
                SELECT d.tenant_id, d.project_id, d.product_key, d.device_key, p.node_type, d.parent_device_id
                FROM iot_devices d
                JOIN iot_products p ON d.product_key = p.product_key
                WHERE d.product_key = ? AND d.device_key = ?
                """ + (enabledOnly ? " AND d.enabled = TRUE" : "");
        List<ThingMessage.DeviceContext> list = jdbcTemplate.query(
                sql,
                deviceContextRowMapper(),
                productKey, deviceKey
        );
        return list.isEmpty() ? null : list.get(0);
    }

    private ThingMessage.DeviceContext loadDeviceContextInScope(
            String tenantId, String projectId, String productKey, String deviceKey
    ) {
        String sql = """
                SELECT d.tenant_id, d.project_id, d.product_key, d.device_key, p.node_type, d.parent_device_id
                FROM iot_devices d
                JOIN iot_products p ON d.product_key = p.product_key
                WHERE d.tenant_id = ? AND d.product_key = ? AND d.device_key = ? AND d.enabled = TRUE
                """ + (projectId != null ? " AND d.project_id = ?" : "");

        Object[] args = projectId != null
                ? new Object[]{tenantId, productKey, deviceKey, projectId}
                : new Object[]{tenantId, productKey, deviceKey};

        List<ThingMessage.DeviceContext> list = jdbcTemplate.query(
                sql,
                deviceContextRowMapper(),
                args
        );
        return list.isEmpty() ? null : list.get(0);
    }

    private List<ThingMessage.DeviceContext> loadSubDevices(String gatewayDeviceId, boolean enabledOnly) {
        String sql = """
                SELECT d.tenant_id, d.project_id, d.product_key, d.device_key, p.node_type, d.parent_device_id
                FROM iot_devices d
                JOIN iot_products p ON d.product_key = p.product_key
                WHERE d.parent_device_id = ?
                """ + (enabledOnly ? " AND d.enabled = TRUE" : "");
        return jdbcTemplate.query(
                sql,
                deviceContextRowMapper(),
                gatewayDeviceId
        );
    }

    private RowMapper<ThingMessage.DeviceContext> deviceContextRowMapper() {
        return (rs, rowNum) -> new ThingMessage.DeviceContext(
                rs.getString("tenant_id"),
                rs.getString("project_id"),
                rs.getString("product_key"),
                rs.getString("device_key"),
                rs.getString("node_type"),
                rs.getString("parent_device_id")
        );
    }

    private ThingModel loadThingModel(String productKey) {
        List<String> jsons = jdbcTemplate.queryForList(
                "SELECT thing_model::text FROM iot_products WHERE product_key = ?",
                String.class, productKey
        );
        if (jsons.isEmpty()) {
            throw new IllegalArgumentException("产品不存在: " + productKey);
        }
        try {
            return objectMapper.readValue(jsons.get(0), ThingModel.class);
        } catch (Exception e) {
            throw new IllegalStateException("产品物模型 JSON 解析失败: " + productKey, e);
        }
    }

    private String toJsonSafe(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception e) {
            return "{}";
        }
    }
}
