package com.iot.platform.admin.domain.device;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * 批量注册设备执行结果（强类型凭证与行级错误明细）
 */
public record BatchRegisterResult(
        int total,
        @JsonProperty("success_count") int successCount,
        @JsonProperty("failed_count") int failedCount,
        List<CreatedDeviceCredential> created,
        List<BatchRegisterError> errors
) {
    public record CreatedDeviceCredential(
            @JsonProperty("device_id") String deviceId,
            @JsonProperty("device_key") String deviceKey,
            String name,
            @JsonProperty("mqtt_username") String mqttUsername,
            @JsonProperty("device_secret") String deviceSecret
    ) {
    }

    public record BatchRegisterError(
            int row,
            @JsonProperty("device_key") String deviceKey,
            String err
    ) {
    }
}
