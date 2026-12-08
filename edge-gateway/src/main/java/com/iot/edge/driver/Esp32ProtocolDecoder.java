package com.iot.edge.driver;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * 边缘侧 ESP32-S3/C3 协议解码与数据清洗器
 * 职责：把 ESP32 原始 TCP 8888 JSON 行（GPS/RID）就地清洗、消除新旧国标语义冲突，
 * 翻译为云端唯一标准的物模型上报载荷，大幅减轻云端负担并节省上行流量。
 *
 * <p>输入/输出标准 JSON 格式示例：
 * <pre>{@code
 * 【1. GPS 原始输入 (TCP 8888 单行 JSON)】
 * {
 *   "SN": "866123456789012",
 *   "gps": {
 *     "date": "2026-11-23",
 *     "time": "090647.00",
 *     "lat": 31.2304160,
 *     "lon": 121.4737010,
 *     "alt_m": 18.5,
 *     "geoid_m": 11.2,
 *     "speed_kmh": 0.125,
 *     "course_deg": 180.0,
 *     "fixq": 1,
 *     "sats": 12,
 *     "hdop": 0.85
 *   }
 * }
 * -> 转换输出 (Topic 后缀: thing/property/post, QoS 1):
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
 * 【2. RID 原始输入 (TCP 8888 单行 JSON)】
 * {
 *   "SN": "866123456789012",
 *   "rid": {
 *     "standard": "GB 46750-2025",
 *     "serial_number": "1581F8HGX261H00A1CJ1",
 *     "source_mac": "AA:BB:CC:DD:EE:FF",
 *     "source_type": "wifi_beacon",
 *     "rssi_dbm": -62,
 *     "drone_class": "轻型",
 *     "status": {
 *       "operation_status": "空中",
 *       "lat": 31.2315000,
 *       "lon": 121.4748000,
 *       "height_m": 65.0
 *     }
 *   }
 * }
 * -> 转换输出 (Topic 后缀: thing/event/rid_detected/post, QoS 0):
 * {
 *   "level": "INFO",
 *   "params": {
 *     "detector_sn": "866123456789012",
 *     "drone_key": "1581F8HGX261H00A1CJ1",
 *     "standard": "GB 46750-2025",
 *     "weight_class": "轻型",
 *     "operation_status": "空中",
 *     "lat": 31.2315000,
 *     "lon": 121.4748000,
 *     "height_m": 65.0
 *   },
 *   "raw": { ...原始整行 JSON... }
 * }
 * }</pre>
 */
public class Esp32ProtocolDecoder {

    private static final String STANDARD_GB_2025 = "GB 46750-2025";
    private static final String STANDARD_GB_2023 = "GB 42590-2023";
    private static final DateTimeFormatter GPS_TIME_FMT = DateTimeFormatter.ofPattern("HHmmss[.SS][.S]");
    private static final Set<String> ABNORMAL_OP_STATUSES = Set.of("紧急", "RID故障", "紧急RID故障");

    private final ObjectMapper objectMapper;

    public Esp32ProtocolDecoder(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public record CloudPublishFrame(String topicSuffix, int qos, Map<String, Object> body) {
    }

    /**
     * 将 ESP32 8888 数据口发来的单行 JSON 翻译为 0..N 条云端标准物模型消息
     */
    public List<CloudPublishFrame> decodeLine(String fallbackDeviceKey, String rawLine) throws Exception {
        JsonNode root = objectMapper.readTree(rawLine);
        List<CloudPublishFrame> frames = new ArrayList<>();

        String payloadSn = textOrNull(root.get("SN"));
        String detectorSn = payloadSn != null ? payloadSn : fallbackDeviceKey;

        // 1. GPS 数据：边缘侧直接过滤 fixq == 0 无效定位
        if (root.has("gps") && root.get("gps").isObject()) {
            JsonNode gps = root.get("gps");
            int fixq = gps.path("fixq").asInt(0);
            if (fixq > 0 && gps.hasNonNull("lat") && gps.hasNonNull("lon")) {
                Map<String, Object> gpsProp = new LinkedHashMap<>();
                gpsProp.put("detector_sn", detectorSn);
                gpsProp.put("lat", gps.get("lat").asDouble());
                gpsProp.put("lon", gps.get("lon").asDouble());
                putIfNotNull(gpsProp, "alt_m", gps.get("alt_m"));
                putIfNotNull(gpsProp, "geoid_m", gps.get("geoid_m"));
                putIfNotNull(gpsProp, "speed_kmh", gps.get("speed_kmh"));
                putIfNotNull(gpsProp, "course_deg", gps.get("course_deg"));
                gpsProp.put("fixq", fixq);
                putIfNotNull(gpsProp, "sats", gps.get("sats"));
                putIfNotNull(gpsProp, "hdop", gps.get("hdop"));
                Instant utc = parseGpsUtc(textOrNull(gps.get("date")), textOrNull(gps.get("time")));
                if (utc != null) {
                    gpsProp.put("gps_utc_time_ms", utc.toEpochMilli());
                }
                frames.add(new CloudPublishFrame(
                        "thing/property/post",
                        1,
                        Map.of("params", Map.of("gps", gpsProp))
                ));
            }
            return frames;
        }

        // 2. RID 数据：消除 GB 46750-2025 与 GB 42590-2023 的 drone_class 语义冲突
        if (root.has("rid") && root.get("rid").isObject()) {
            JsonNode rid = root.get("rid");
            Map<String, Object> eventParams = normalizeRid(detectorSn, rid);
            frames.add(new CloudPublishFrame(
                    "thing/event/rid_detected/post",
                    0,
                    Map.of("level", "INFO", "params", eventParams, "raw", root)
            ));

            Object opStatus = eventParams.get("operation_status");
            if (opStatus != null && ABNORMAL_OP_STATUSES.contains(opStatus.toString())) {
                frames.add(new CloudPublishFrame(
                        "thing/event/rid_abnormal_status/post",
                        1,
                        Map.of("level", "ERROR", "params", eventParams, "raw", root)
                ));
            }
        }
        return frames;
    }

    private Map<String, Object> normalizeRid(String detectorSn, JsonNode rid) {
        Map<String, Object> map = new LinkedHashMap<>();
        String standard = textOrNull(rid.get("standard"));
        String droneSn = textOrNull(rid.get("serial_number"));
        String sourceMac = textOrNull(rid.get("source_mac"));
        String droneKey = droneSn != null ? droneSn : (sourceMac != null ? "MAC:" + sourceMac : "ANON:" + detectorSn);

        map.put("detector_sn", detectorSn);
        map.put("drone_key", droneKey);
        map.put("drone_sn", droneSn);
        map.put("source_mac", sourceMac);
        map.put("standard", standard);
        map.put("protocol_version", textOrNull(rid.get("protocol_version")));
        map.put("source_type", textOrNull(rid.get("source_type")));
        putIfNotNull(map, "channel", rid.get("channel"));
        map.put("channel_desc", textOrNull(rid.get("channel_desc")));
        putIfNotNull(map, "rssi_dbm", rid.get("rssi_dbm"));
        putIfNotNull(map, "capture_time_ms", rid.get("capture_time_ms"));
        putIfNotNull(map, "payload_timestamp_ms", rid.get("timestamp_ms"));
        putIfNotNull(map, "timestamp_accuracy", rid.get("timestamp_accuracy"));
        map.put("drone_model", textOrNull(rid.get("drone_model")));
        map.put("real_name_registration", textOrNull(rid.get("real_name_registration")));
        map.put("operator_id", textOrNull(rid.get("operator_id")));
        map.put("operation_category", textOrNull(rid.get("operation_category")));

        String droneClass = textOrNull(rid.get("drone_class"));
        if (STANDARD_GB_2025.equalsIgnoreCase(standard)) {
            map.put("weight_class", droneClass);
            map.put("ua_type", null);
        } else if (STANDARD_GB_2023.equalsIgnoreCase(standard)) {
            map.put("weight_class", null);
            map.put("ua_type", droneClass);
        }

        JsonNode drone = rid.get("drone");
        if (drone != null && drone.isObject()) {
            putIfNotNull(map, "drone_lat", drone.get("latitude"));
            putIfNotNull(map, "drone_lon", drone.get("longitude"));
            putIfNotNull(map, "altitude_m", drone.get("altitude"));
            putIfNotNull(map, "relative_altitude_m", drone.get("relative_altitude"));
            putIfNotNull(map, "barometric_altitude_m", drone.get("barometric_altitude"));
            putIfNotNull(map, "ground_speed_mps", drone.get("ground_speed"));
            putIfNotNull(map, "vertical_speed_mps", drone.get("vertical_speed"));
            putIfNotNull(map, "track_angle_deg", drone.get("track_angle"));
        }

        JsonNode gcs = rid.get("gcs");
        if (gcs != null && gcs.isObject()) {
            map.put("gcs_type", textOrNull(gcs.get("type")));
            putIfNotNull(map, "gcs_lat", gcs.get("latitude"));
            putIfNotNull(map, "gcs_lon", gcs.get("longitude"));
            putIfNotNull(map, "gcs_alt_m", gcs.get("altitude"));
        }

        JsonNode status = rid.get("status");
        if (status != null && status.isObject()) {
            map.put("operation_status", textOrNull(status.get("operation_status")));
            map.put("coordinate_system", textOrNull(status.get("coordinate_system")));
            putIfNotNull(map, "horizontal_accuracy", status.get("horizontal_accuracy"));
            putIfNotNull(map, "vertical_accuracy", status.get("vertical_accuracy"));
            putIfNotNull(map, "speed_accuracy", status.get("speed_accuracy"));
        }
        return map;
    }

    private Instant parseGpsUtc(String dateStr, String timeStr) {
        if (dateStr == null || timeStr == null) {
            return null;
        }
        try {
            return LocalDate.parse(dateStr).atTime(LocalTime.parse(timeStr, GPS_TIME_FMT)).toInstant(ZoneOffset.UTC);
        } catch (Exception ignored) {
            return null;
        }
    }

    private String textOrNull(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        String text = node.asText();
        return (text == null || text.isBlank()) ? null : text.trim();
    }

    private void putIfNotNull(Map<String, Object> map, String key, JsonNode node) {
        if (node == null || node.isNull()) {
            return;
        }
        if (node.isIntegralNumber()) {
            map.put(key, node.asLong());
        } else if (node.isFloatingPointNumber()) {
            map.put(key, node.asDouble());
        } else if (node.isBoolean()) {
            map.put(key, node.asBoolean());
        } else {
            map.put(key, node.asText());
        }
    }
}
