package com.iot.platform.mqtt;

/**
 * 云端唯一标准物模型 MQTT Topic 规范
 * 所有直连设备与边缘网关代理的子设备统一使用：sys/{productKey}/{deviceKey}/thing/...
 */
public final class MqttTopicConstants {

    public static final String SYS_PREFIX = "sys/";

    private MqttTopicConstants() {
    }

    public record ParsedTopic(String productKey, String deviceKey, String rest) {
        public String deviceId() {
            return productKey + ":" + deviceKey;
        }
    }

    public static String serviceInvokeTopic(String productKey, String deviceKey, String serviceId) {
        return SYS_PREFIX + productKey + "/" + deviceKey + "/thing/service/" + serviceId + "/invoke";
    }

    public static String sharedSysWildcard(String shareGroup, String suffix) {
        return "$share/" + shareGroup + "/" + SYS_PREFIX + "+/+/thing/" + suffix;
    }

    public static String serviceReplyWildcard() {
        return SYS_PREFIX + "+/+/thing/service/+/reply";
    }

    public static ParsedTopic parse(String topic) {
        if (topic == null || !topic.startsWith(SYS_PREFIX)) {
            return null;
        }
        String remainder = topic.substring(SYS_PREFIX.length());
        String[] parts = remainder.split("/", 3);
        if (parts.length < 3 || parts[0].isBlank() || parts[1].isBlank()) {
            return null;
        }
        return new ParsedTopic(parts[0], parts[1], parts[2]);
    }
}
