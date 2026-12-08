package com.iot.platform.rule;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.iot.platform.thing.engine.ThingEventBroadcast;
import com.iot.platform.thing.model.ThingMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 平台通用数据转发引擎（100% 业务无关）
 * 监听标准物模型广播事件，按租户/项目配置的 iot_forward_rules 异步推送至外部 Webhook 或 Redis Stream。
 */
@Service
public class DataForwardService {

    private static final Logger log = LoggerFactory.getLogger(DataForwardService.class);

    private final JdbcTemplate jdbcTemplate;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public DataForwardService(
            JdbcTemplate jdbcTemplate,
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .build();
    }

    private record ForwardRule(
            String ruleId,
            String targetType,
            String targetConfigJson
    ) {
    }

    @Async
    @EventListener
    public void onThingBroadcast(ThingEventBroadcast broadcast) {
        ThingMessage.DeviceContext dev = broadcast.device();
        ThingMessage msg = broadcast.message();

        String msgType;
        String eventId = "*";
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("tenant_id", dev.tenantId());
        envelope.put("project_id", dev.projectId());
        envelope.put("product_key", dev.productKey());
        envelope.put("device_key", dev.deviceKey());

        if (msg instanceof ThingMessage.PropertyPost prop) {
            msgType = "PROPERTY";
            envelope.put("type", msgType);
            envelope.put("ts", prop.timestamp().toString());
            envelope.put("params", prop.properties());
        } else if (msg instanceof ThingMessage.EventPost event) {
            msgType = "EVENT";
            eventId = event.eventId();
            envelope.put("type", msgType);
            envelope.put("event_id", event.eventId());
            envelope.put("level", event.level());
            envelope.put("ts", event.timestamp().toString());
            envelope.put("params", event.data());
        } else if (msg instanceof ThingMessage.StatusChange status) {
            msgType = "STATUS";
            envelope.put("type", msgType);
            envelope.put("ts", status.timestamp().toString());
            envelope.put("online", status.online());
            envelope.put("reason", status.reason());
        } else {
            return;
        }

        List<ForwardRule> rules = findMatchingRules(dev.tenantId(), dev.projectId(), dev.productKey(), msgType, eventId);
        if (rules.isEmpty()) {
            return;
        }

        String jsonBody;
        try {
            jsonBody = objectMapper.writeValueAsString(envelope);
        } catch (Exception e) {
            log.warn("Failed to serialize forward envelope: {}", e.getMessage());
            return;
        }

        for (ForwardRule rule : rules) {
            executeForward(rule, envelope, jsonBody);
        }
    }

    private List<ForwardRule> findMatchingRules(
            String tenantId, String projectId, String productKey, String msgType, String eventId
    ) {
        return jdbcTemplate.query("""
                SELECT rule_id, target_type, target_config::text AS target_config
                FROM iot_forward_rules
                WHERE tenant_id = ?
                  AND enabled = TRUE
                  AND (project_id IS NULL OR project_id = ?)
                  AND (product_key = '*' OR product_key = ?)
                  AND (message_type = '*' OR message_type = ?)
                  AND (event_id = '*' OR event_id = ?)
                """,
                (rs, rowNum) -> new ForwardRule(
                        rs.getString("rule_id"),
                        rs.getString("target_type"),
                        rs.getString("target_config")
                ),
                tenantId, projectId, productKey, msgType, eventId
        );
    }

    private void executeForward(ForwardRule rule, Map<String, Object> envelope, String jsonBody) {
        try {
            JsonNode cfg = objectMapper.readTree(rule.targetConfigJson());
            if ("REDIS_STREAM".equalsIgnoreCase(rule.targetType())) {
                String streamKey = cfg.path("stream_key").asText("");
                if (!streamKey.isBlank()) {
                    Map<String, String> recordMap = Map.of(
                            "type", String.valueOf(envelope.get("type")),
                            "product_key", String.valueOf(envelope.get("product_key")),
                            "device_key", String.valueOf(envelope.get("device_key")),
                            "payload", jsonBody
                    );
                    redisTemplate.opsForStream().add(StreamRecords.string(recordMap).withStreamKey(streamKey));
                }
            } else if ("WEBHOOK".equalsIgnoreCase(rule.targetType())) {
                String url = cfg.path("url").asText("");
                if (!url.isBlank()) {
                    HttpRequest.Builder reqBuilder = HttpRequest.newBuilder()
                            .uri(URI.create(url))
                            .timeout(Duration.ofSeconds(5))
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString(jsonBody));

                    JsonNode headers = cfg.path("headers");
                    if (headers.isObject()) {
                        headers.fields().forEachRemaining(e -> reqBuilder.header(e.getKey(), e.getValue().asText()));
                    }
                    httpClient.sendAsync(reqBuilder.build(), HttpResponse.BodyHandlers.discarding())
                            .whenComplete((resp, err) -> {
                                if (err != null) {
                                    log.warn("Webhook rule={} failed: {}", rule.ruleId(), err.getMessage());
                                } else if (resp.statusCode() >= 400) {
                                    log.warn("Webhook rule={} returned HTTP {}", rule.ruleId(), resp.statusCode());
                                }
                            });
                }
            }
        } catch (Exception e) {
            log.warn("Forward rule={} execution error: {}", rule.ruleId(), e.getMessage());
        }
    }
}
