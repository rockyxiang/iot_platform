package com.iot.platform.admin.interfaces.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.iot.platform.thing.model.ThingModel;

import java.util.List;
import java.util.Map;

/**
 * 接口层强类型请求 DTO（使用 @JsonProperty 保持对外 snake_case JSON 契约不变）
 */
public final class ApiRequests {

    private ApiRequests() {
    }

    public record CreateProjectRequest(
            @JsonProperty("project_id") String projectId,
            String name,
            String description
    ) {
    }

    public record CreateProductRequest(
            @JsonProperty("product_key") String productKey,
            String name,
            @JsonProperty("node_type") String nodeType,
            @JsonProperty("thing_model") ThingModel thingModel,
            String description
    ) {
    }

    public record UpdateProductRequest(
            String name,
            @JsonProperty("node_type") String nodeType,
            String description
    ) {
    }

    public record PublishTslVersionRequest(
            String version,
            @JsonProperty("release_notes") String releaseNotes,
            @JsonProperty("thing_model") ThingModel thingModel
    ) {
    }

    public record UpdateTslVersionStatusRequest(
            String status
    ) {
    }

    public record RegisterDeviceRequest(
            @JsonProperty("product_key") String productKey,
            @JsonProperty("device_key") String deviceKey,
            @JsonProperty("project_id") String projectId,
            @JsonProperty("parent_device_id") String parentDeviceId,
            String name,
            @JsonProperty("device_secret") String deviceSecret
    ) {
    }

    public record UpdateDeviceRequest(
            @JsonProperty("project_id") String projectId,
            @JsonProperty("parent_device_id") String parentDeviceId,
            String name,
            @JsonProperty("device_secret") String deviceSecret,
            Boolean enabled
    ) {
    }

    public record BatchDeviceRow(
            @JsonProperty("device_key") String deviceKey,
            String name,
            @JsonProperty("device_secret") String deviceSecret
    ) {
    }

    public record BatchRegisterDeviceRequest(
            @JsonProperty("product_key") String productKey,
            @JsonProperty("project_id") String projectId,
            @JsonProperty("parent_device_id") String parentDeviceId,
            List<BatchDeviceRow> devices
    ) {
    }

    public record CreateRuleRequest(
            @JsonProperty("rule_id") String ruleId,
            @JsonProperty("project_id") String projectId,
            String name,
            @JsonProperty("product_key") String productKey,
            @JsonProperty("message_type") String messageType,
            @JsonProperty("event_id") String eventId,
            @JsonProperty("target_type") String targetType,
            @JsonProperty("target_config") Map<String, Object> targetConfig
    ) {
    }

    public record UpsertRoleRequest(
            @JsonProperty("role_key") String roleKey,
            String name,
            String description,
            List<String> permissions
    ) {
    }

    public record AddMemberRequest(
            String name,
            String account,
            @JsonProperty("role_key") String roleKey,
            @JsonProperty("project_scope") String projectScope
    ) {
    }

    public record UpdateMemberStatusRequest(boolean enabled) {
    }
}
