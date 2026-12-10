package com.iot.platform.mqtt;

import com.fasterxml.jackson.databind.JsonNode;
import com.iot.platform.config.MqttProperties;
import com.iot.platform.thing.engine.ThingEngineService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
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
import java.util.concurrent.ConcurrentHashMap;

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
    private static final String CLIENT_MAPPING_PREFIX = "iot:mqtt:client:";
    private static final Duration CLIENT_MAPPING_TTL = Duration.ofDays(7);

    private final MqttProperties mqttProperties;
    private final JdbcTemplate jdbcTemplate;
    private final ThingEngineService thingEngine;
    private final StringRedisTemplate redisTemplate;
    private final ConcurrentHashMap<String, String> clientDeviceCache = new ConcurrentHashMap<>();

    public MqttWebhookController(
            MqttProperties mqttProperties,
            JdbcTemplate jdbcTemplate,
            ThingEngineService thingEngine,
            StringRedisTemplate redisTemplate
    ) {
        this.mqttProperties = mqttProperties;
        this.jdbcTemplate = jdbcTemplate;
        this.thingEngine = thingEngine;
        this.redisTemplate = redisTemplate;
    }

    @PostMapping("/auth/register")
    public Map<String, Object> authOnRegister(@RequestBody JsonNode body) {
        String username = body.path("username").asText("");
        String password = body.path("password").asText("");
        String clientId = extractClientId(body);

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
            String deviceId = parts[0] + ":" + parts[1];
            if (!clientId.isBlank()) {
                clientDeviceCache.put(clientId, deviceId);
                if (redisTemplate != null) {
                    try {
                        redisTemplate.opsForValue().set(CLIENT_MAPPING_PREFIX + clientId, deviceId, CLIENT_MAPPING_TTL);
                    } catch (Exception e) {
                        log.debug("Failed to cache MQTT client mapping in Redis: {}", e.getMessage());
                    }
                }
            }
            try {
                thingEngine.handleOnline(parts[0], parts[1], "vernemq_connect");
            } catch (Exception e) {
                log.warn("Failed to mark device {} online on register: {}", deviceId, e.getMessage());
            }
            log.info("VerneMQ register allowed: product={}, device={}, clientId={}", parts[0], parts[1], clientId);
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
     * 断线事件：根据 client_id 映射解析真实设备；若离线的是边缘网关，同时级联标记其名下子设备离线
     */
    @PostMapping("/event/offline")
    public Map<String, Object> onClientOffline(@RequestBody JsonNode body) {
        String clientId = extractClientId(body);
        if (clientId.isBlank() || clientId.startsWith("iot-backend") || clientId.equals(mqttProperties.getClientId())) {
            return Map.of();
        }

        String deviceId = resolveDeviceId(clientId);
        if (deviceId != null && deviceId.contains(":")) {
            String[] parts = deviceId.split(":", 2);
            if (parts.length == 2 && !parts[0].isBlank() && !parts[1].isBlank()) {
                clientDeviceCache.remove(clientId, deviceId);
                if (redisTemplate != null) {
                    try {
                        redisTemplate.delete(CLIENT_MAPPING_PREFIX + clientId);
                    } catch (Exception e) {
                        log.debug("Failed to delete MQTT client mapping in Redis: {}", e.getMessage());
                    }
                }
                log.info("VerneMQ offline webhook received: clientId={}, device={}", clientId, deviceId);
                thingEngine.handleOffline(parts[0], parts[1], "vernemq_offline");
                return Map.of();
            }
        }
        log.warn("VerneMQ offline webhook ignored (unmapped client_id): {}", clientId);
        return Map.of();
    }

    private String resolveDeviceId(String clientId) {
        String cached = clientDeviceCache.get(clientId);
        if (cached != null && !cached.isBlank()) {
            return cached;
        }
        if (redisTemplate != null) {
            try {
                String fromRedis = redisTemplate.opsForValue().get(CLIENT_MAPPING_PREFIX + clientId);
                if (fromRedis != null && !fromRedis.isBlank()) {
                    return fromRedis;
                }
            } catch (Exception e) {
                log.debug("Failed to read MQTT client mapping from Redis: {}", e.getMessage());
            }
        }
        return clientId.contains(":") ? clientId : null;
    }

    private String extractClientId(JsonNode body) {
        String clientId = body.path("client_id").asText("");
        if (clientId.isBlank()) {
            clientId = body.path("clientid").asText("");
        }
        return clientId;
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
