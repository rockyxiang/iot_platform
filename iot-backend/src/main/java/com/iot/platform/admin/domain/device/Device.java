package com.iot.platform.admin.domain.device;

import java.util.UUID;

/**
 * 设备聚合根（封装设备标识组装、MQTT 凭证生成与默认密钥策略）
 */
public record Device(
        String deviceId,
        String tenantId,
        String projectId,
        String productKey,
        String deviceKey,
        String parentDeviceId,
        String name,
        String deviceSecret
) {
    public static Device register(
            String tenantId,
            String projectId,
            String productKey,
            String deviceKey,
            String parentDeviceId,
            String name,
            String deviceSecret,
            boolean autoGenerateSecret
    ) {
        if (productKey == null || productKey.isBlank()) {
            throw new IllegalArgumentException("product_key is required");
        }
        if (deviceKey == null || deviceKey.isBlank()) {
            throw new IllegalArgumentException("device_key is required");
        }
        if (projectId == null || projectId.isBlank()) {
            throw new IllegalArgumentException("project_id is required");
        }
        String secret = (deviceSecret != null && !deviceSecret.isBlank()) ? deviceSecret.trim() : null;
        if (secret == null) {
            if (!autoGenerateSecret) {
                throw new IllegalArgumentException("device_secret is required");
            }
            secret = "sec_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        }

        String pk = productKey.trim();
        String dk = deviceKey.trim();
        String safeName = (name != null && !name.isBlank()) ? name.trim() : dk;
        String safeParent = (parentDeviceId != null && !parentDeviceId.isBlank()) ? parentDeviceId.trim() : null;

        return new Device(pk + ":" + dk, tenantId, projectId.trim(), pk, dk, safeParent, safeName, secret);
    }

    public String mqttUsername() {
        return productKey + "&" + deviceKey;
    }
}
