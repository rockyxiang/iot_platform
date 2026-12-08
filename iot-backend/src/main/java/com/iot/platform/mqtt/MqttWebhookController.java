package com.iot.platform.mqtt;

import com.fasterxml.jackson.databind.JsonNode;
import com.iot.platform.config.MqttProperties;
import com.iot.platform.thing.engine.ThingEngineService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * VerneMQ Webhook 鉴权与 ACL 控制器（支持直连设备 + 边缘网关代理子设备）
 */
@RestController
@RequestMapping("/internal/mqtt")
public class MqttWebhookController {

    private static final Logger log = LoggerFactory.getLogger(MqttWebhookController.class);
    private static final Map<String, Object> OK = Map.of("result", "ok");
    private static final Map<String, Object> DENY = Map.of("result", Map.of("error", "not_authorized"));
    private static final CacheControl ACL_OK_CACHE = CacheControl.maxAge(Duration.ofSeconds(600));
    private static final CacheControl NO_CACHE = CacheControl.noStore();

    private final MqttProperties mqttProperties;
    private final JdbcTemplate jdbcTemplate;
    private final ThingEngineService thingEngine;

    public MqttWebhookController(
            MqttProperties mqttProperties,
            JdbcTemplate jdbcTemplate,
            ThingEngineService thingEngine
    ) {
        this.mqttProperties = mqttProperties;
        this.jdbcTemplate = jdbcTemplate;
        this.thingEngine = thingEngine;
    }

    @PostMapping("/auth/register")
    public Map<String, Object> authOnRegister(@RequestBody JsonNode body) {
        String username = body.path("username").asText("");
        String password = body.path("password").asText("");

        if (isBackendUser(username)) {
            return mqttProperties.getPassword().equals(password) ? OK : DENY;
        }

        String[] parts = splitDeviceUsername(username);
        if (parts == null || password.isBlank()) {
            return DENY;
        }

        List<String> secrets = jdbcTemplate.queryForList("""
                SELECT d.device_secret
                FROM iot_devices d
                JOIN iot_tenants t ON d.tenant_id = t.tenant_id
                WHERE d.product_key = ? AND d.device_key = ? AND d.enabled = TRUE AND t.status = 'ACTIVE'
                """, String.class, parts[0], parts[1]);

        if (!secrets.isEmpty() && secrets.get(0).equals(password)) {
            log.info("VerneMQ register allowed: product={}, device={}", parts[0], parts[1]);
            return OK;
        }
        return DENY;
    }

    /**
     * 发布权限校验：允许设备发布自己的标准 Topic；若为边缘网关，同时允许代理旗下所有子设备发布
     * 放行时返回 Cache-Control: max-age=600，由 VerneMQ ETS 内存缓存，避免高频上报反复回调 HTTP
     */
    @PostMapping("/auth/publish")
    public ResponseEntity<Map<String, Object>> authOnPublish(@RequestBody JsonNode body) {
        String username = body.path("username").asText("");
        String topic = body.path("topic").asText("");

        if (isBackendUser(username)) {
            return cachedOk();
        }
        String[] caller = splitDeviceUsername(username);
        MqttTopicConstants.ParsedTopic target = MqttTopicConstants.parse(topic);
        if (caller == null || target == null || topic.endsWith("/invoke")) {
            return uncachedDeny();
        }

        String callerDeviceId = caller[0] + ":" + caller[1];
        return isSelfOrOwnedSubDevice(callerDeviceId, target.deviceId()) ? cachedOk() : uncachedDeny();
    }

    /**
     * 订阅权限校验：允许设备订阅自己的 service/+/invoke；若为边缘网关，允许代订阅旗下子设备的指令通道
     * 放行时返回 Cache-Control: max-age=600，由 VerneMQ ETS 内存缓存
     */
    @PostMapping("/auth/subscribe")
    public ResponseEntity<Map<String, Object>> authOnSubscribe(@RequestBody JsonNode body) {
        String username = body.path("username").asText("");
        if (isBackendUser(username)) {
            return cachedOk();
        }

        String[] caller = splitDeviceUsername(username);
        if (caller == null) {
            return uncachedDeny();
        }
        String callerDeviceId = caller[0] + ":" + caller[1];

        JsonNode topics = body.path("topics");
        if (!topics.isArray() || topics.isEmpty()) {
            return uncachedDeny();
        }
        for (JsonNode item : topics) {
            String topic = item.path("topic").asText("");
            MqttTopicConstants.ParsedTopic target = MqttTopicConstants.parse(topic);
            if (target == null || !target.rest().startsWith("thing/service/") || !topic.endsWith("/invoke")) {
                return uncachedDeny();
            }
            if (!isSelfOrOwnedSubDevice(callerDeviceId, target.deviceId())) {
                log.warn("VerneMQ subscribe denied: caller={}, topic={}", callerDeviceId, topic);
                return uncachedDeny();
            }
        }
        return cachedOk();
    }

    private ResponseEntity<Map<String, Object>> cachedOk() {
        return ResponseEntity.ok().cacheControl(ACL_OK_CACHE).body(OK);
    }

    private ResponseEntity<Map<String, Object>> uncachedDeny() {
        return ResponseEntity.ok().cacheControl(NO_CACHE).body(DENY);
    }

    /**
     * 断线事件：若离线的是边缘网关，同时级联标记其名下子设备离线
     */
    @PostMapping("/event/offline")
    public Map<String, Object> onClientOffline(@RequestBody JsonNode body) {
        String clientId = body.path("client_id").asText("");
        if (!clientId.startsWith("iot-backend") && clientId.contains(":")) {
            String[] parts = clientId.split(":", 2);
            if (parts.length == 2) {
                thingEngine.handleOffline(parts[0], parts[1], "vernemq_offline");
            }
        }
        return Map.of();
    }

    private boolean isSelfOrOwnedSubDevice(String callerDeviceId, String targetDeviceId) {
        if (callerDeviceId.equals(targetDeviceId)) {
            return true;
        }
        Integer count = jdbcTemplate.queryForObject("""
                SELECT COUNT(1)
                FROM iot_devices
                WHERE device_id = ? AND parent_device_id = ? AND enabled = TRUE
                """, Integer.class, targetDeviceId, callerDeviceId);
        return count != null && count > 0;
    }

    private boolean isBackendUser(String username) {
        return mqttProperties.getUsername().equals(username);
    }

    private String[] splitDeviceUsername(String username) {
        if (username == null || !username.contains("&")) {
            return null;
        }
        String[] parts = username.split("&", 2);
        return (parts.length == 2 && !parts[0].isBlank() && !parts[1].isBlank()) ? parts : null;
    }
}
