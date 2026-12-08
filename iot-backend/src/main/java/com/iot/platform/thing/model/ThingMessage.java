package com.iot.platform.thing.model;

import java.time.Instant;
import java.util.Map;

/**
 * 平台内部统一流转的标准物模型消息（云端只认唯一标准物模型协议）
 */
public sealed interface ThingMessage permits
        ThingMessage.PropertyPost,
        ThingMessage.EventPost,
        ThingMessage.ServiceReply,
        ThingMessage.StatusChange {

    /**
     * 设备身份、节点类型与租户/项目归属快照
     */
    record DeviceContext(
            String tenantId,
            String projectId,
            String productKey,
            String deviceKey,
            String nodeType,
            String parentDeviceId
    ) {
        public String deviceId() {
            return productKey + ":" + deviceKey;
        }
    }

    record PropertyPost(
            Instant timestamp,
            Map<String, Object> properties
    ) implements ThingMessage {
    }

    record EventPost(
            Instant timestamp,
            String eventId,
            String level,
            Map<String, Object> data,
            String rawPayload
    ) implements ThingMessage {
    }

    record ServiceReply(
            Instant timestamp,
            String reqId,
            String serviceId,
            boolean ok,
            Map<String, Object> data,
            String errorMessage
    ) implements ThingMessage {
    }

    record StatusChange(
            Instant timestamp,
            boolean online,
            String reason
    ) implements ThingMessage {
    }
}
