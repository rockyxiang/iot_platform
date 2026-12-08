package com.iot.platform.thing.model;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * 平台标准物模型定义 (TSL - Thing Specification Language)
 * 任何品类的设备只需通过 JSON 定义 Properties / Events / Services，即可免改底座接入平台
 */
public record ThingModel(
        String version,
        List<PropertySpec> properties,
        List<EventSpec> events,
        List<ServiceSpec> services
) {
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PropertySpec(
            String identifier,
            String name,
            String dataType,       // int / long / double / string / bool / enum / struct / array
            String accessMode,     // r / rw
            Double min,
            Double max,
            String unit,
            List<String> enumValues,
            List<PropertySpec> specs // struct 复合类型的子字段定义
    ) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record EventSpec(
            String identifier,
            String name,
            String level,                  // INFO / WARN / ERROR
            List<PropertySpec> outputs     // 事件上报数据结构（支持 struct 嵌套 specs）
    ) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ServiceSpec(
            String identifier,
            String name,
            List<ParamSpec> inputs,        // 服务调用入参
            List<PropertySpec> outputs     // 服务回执出参（支持 struct 嵌套 specs）
    ) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ParamSpec(
            String identifier,
            String dataType,       // int / long / double / string / bool / enum / struct / array
            Boolean required,
            Double min,
            Double max,
            List<String> enumValues
    ) {
    }
}
