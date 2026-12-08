package com.iot.platform.codec;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iot.platform.mqtt.MqttTopicConstants;
import com.iot.platform.thing.model.ThingMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * 云端唯一标准物模型 JSON 编解码器
 * 私有硬件协议的编解码全部下沉至边缘网关 (edge-gateway)，云端只收发标准物模型报文。
 *
 * <p>标准物模型 JSON 报文格式规范：
 * <pre>{@code
 * 1. 属性上报 Topic: sys/{productKey}/{deviceKey}/thing/property/post
 * {
 *   "params": {
 *     "gps": {
 *       "detector_sn": "866123456789012",
 *       "lat": 31.2304160,
 *       "lon": 121.4737010,
 *       "alt_m": 18.5,
 *       "geoid_m": 11.2,
 *       "speed_kmh": 0.125,
 *       "course_deg": 180.0,
 *       "fixq": 1,
 *       "sats": 12,
 *       "hdop": 0.85,
 *       "gps_utc_time_ms": 1795424807000
 *     }
 *   }
 * }
 *
 * 2. 事件上报 Topic: sys/{productKey}/{deviceKey}/thing/event/{eventId}/post
 * {
 *   "level": "INFO",
 *   "params": {
 *     "detector_sn": "866123456789012",
 *     "drone_key": "1581F8HGX261H00A1CJ1",
 *     "standard": "GB 46750-2025",
 *     "weight_class": "轻型",
 *     "lat": 31.2315000,
 *     "lon": 121.4748000,
 *     "height_m": 65.0,
 *     "operation_status": "空中"
 *   },
 *   "raw": { ...可选原始硬件报文留痕... }
 * }
 *
 * 3. 在线状态上报 Topic: sys/{productKey}/{deviceKey}/thing/status
 * {
 *   "online": true,
 *   "reason": "tcp_connected"
 * }
 *
 * 4. 服务下发 Topic: sys/{productKey}/{deviceKey}/thing/service/{serviceId}/invoke
 * {
 *   "req_id": "req-20261123-001",
 *   "service": "set_gps",
 *   "params": {
 *     "interval_ms": 5000
 *   }
 * }
 *
 * 5. 服务回执 Topic: sys/{productKey}/{deviceKey}/thing/service/{serviceId}/reply
 * {
 *   "req_id": "req-20261123-001",
 *   "ok": true,
 *   "interval_ms": 5000】】
 * }
 * // 失败示例: {"req_id": "req-20261123-001", "ok": false, "err": "invalid interval_ms"}
 * }</pre>
 */
@Component
public class StandardTslCodec {

    private static final Logger log = LoggerFactory.getLogger(StandardTslCodec.class);

    private final ObjectMapper objectMapper;

    public StandardTslCodec(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public record EncodedCommand(String topic, byte[] payload) {
    }

    public List<ThingMessage> decode(String topic, byte[] payload) {
        String raw = new String(payload, StandardCharsets.UTF_8);
        Instant now = Instant.now();
        try {
            JsonNode root = objectMapper.readTree(raw);
            if (topic.endsWith("/thing/status")) {
                return List.of(new ThingMessage.StatusChange(
                        now,
                        root.path("online").asBoolean(false),
                        root.path("reason").asText("status_report")
                ));
            }
            if (topic.endsWith("/thing/property/post")) {
                JsonNode paramsNode = root.has("params") ? root.get("params") : root;
                Map<String, Object> props = objectMapper.convertValue(paramsNode, new TypeReference<>() {});
                return List.of(new ThingMessage.PropertyPost(now, props));
            }
            if (topic.contains("/thing/event/") && topic.endsWith("/post")) {
                String eventId = extractMiddleSegment(topic, "/thing/event/", "/post");
                String level = root.path("level").asText("INFO");
                JsonNode dataNode = root.has("params") ? root.get("params") : root;
                Map<String, Object> data = objectMapper.convertValue(dataNode, new TypeReference<>() {});
                String rawRef = root.hasNonNull("raw") ? root.get("raw").toString() : raw;
                return List.of(new ThingMessage.EventPost(now, eventId, level, data, rawRef));
            }
            if (topic.contains("/thing/service/") && topic.endsWith("/reply")) {
                String serviceId = extractMiddleSegment(topic, "/thing/service/", "/reply");
                String reqId = root.path("req_id").asText("");
                boolean ok = root.path("ok").asBoolean(false);
                Map<String, Object> data = objectMapper.convertValue(root, new TypeReference<>() {});
                String err = ok ? null : root.path("err").asText("device_error");
                return List.of(new ThingMessage.ServiceReply(now, reqId, serviceId, ok, data, err));
            }
        } catch (Exception e) {
            log.warn("Failed to decode standard TSL message on topic={}: {}", topic, e.getMessage());
        }
        return List.of();
    }

    public EncodedCommand encodeServiceInvoke(
            String productKey,
            String deviceKey,
            String reqId,
            String serviceId,
            Map<String, Object> params
    ) {
        try {
            ObjectNode body = objectMapper.createObjectNode();
            body.put("req_id", reqId);
            body.put("service", serviceId);
            body.set("params", objectMapper.valueToTree(params != null ? params : Map.of()));
            String topic = MqttTopicConstants.serviceInvokeTopic(productKey, deviceKey, serviceId);
            return new EncodedCommand(topic, objectMapper.writeValueAsBytes(body));
        } catch (Exception e) {
            throw new IllegalArgumentException("标准服务指令编码失败: " + e.getMessage(), e);
        }
    }

    private String extractMiddleSegment(String topic, String startMarker, String endMarker) {
        int s = topic.indexOf(startMarker);
        int e = topic.lastIndexOf(endMarker);
        if (s < 0 || e <= s + startMarker.length()) {
            return "unknown";
        }
        return topic.substring(s + startMarker.length(), e);
    }
}
