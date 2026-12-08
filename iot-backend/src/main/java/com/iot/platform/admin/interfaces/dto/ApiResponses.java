package com.iot.platform.admin.interfaces.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.iot.platform.admin.domain.device.BatchRegisterResult;

import java.util.List;

/**
 * 接口层强类型响应 DTO
 */
public final class ApiResponses {

    private ApiResponses() {
    }

    public record ApiErrorResponse(boolean ok, String err) {
        public static ApiErrorResponse fail(String err) {
            return new ApiErrorResponse(false, err);
        }
    }

    public record ProjectActionResponse(
            boolean ok,
            @JsonProperty("project_id") String projectId
    ) {
    }

    public record ProductActionResponse(
            boolean ok,
            @JsonProperty("product_key") String productKey
    ) {
    }

    public record TslVersionActionResponse(
            boolean ok,
            @JsonProperty("product_key") String productKey,
            String version
    ) {
    }

    public record RegisterDeviceResponse(
            boolean ok,
            @JsonProperty("device_id") String deviceId,
            @JsonProperty("parent_device_id") String parentDeviceId,
            @JsonProperty("mqtt_username") String mqttUsername,
            @JsonProperty("mqtt_client_id") String mqttClientId
    ) {
    }

    public record BatchRegisterResponse(
            boolean ok,
            int total,
            @JsonProperty("success_count") int successCount,
            @JsonProperty("failed_count") int failedCount,
            List<BatchRegisterResult.CreatedDeviceCredential> created,
            List<BatchRegisterResult.BatchRegisterError> errors
    ) {
        public static BatchRegisterResponse from(BatchRegisterResult result) {
            return new BatchRegisterResponse(
                    true,
                    result.total(),
                    result.successCount(),
                    result.failedCount(),
                    result.created(),
                    result.errors()
            );
        }
    }

    public record RuleActionResponse(
            boolean ok,
            @JsonProperty("rule_id") String ruleId
    ) {
    }

    public record RoleActionResponse(
            boolean ok,
            @JsonProperty("role_key") String roleKey
    ) {
    }

    public record MemberActionResponse(
            boolean ok,
            @JsonProperty("user_id") String userId
    ) {
    }
}
