package com.iot.platform.thing.model;

import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 物模型参数校验器：在下发服务指令前自动按产品 TSL 校验必填项、数据类型、数值范围与枚举值
 */
@Component
public class ThingModelValidator {

    public void validateServiceInputs(ThingModel model, String serviceId, Map<String, Object> params) {
        if (model == null || model.services() == null) {
            throw new IllegalArgumentException("产品尚未配置物模型服务定义");
        }
        ThingModel.ServiceSpec spec = model.services().stream()
                .filter(s -> serviceId.equals(s.identifier()))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("物模型中未定义服务: " + serviceId));

        if (spec.inputs() == null || spec.inputs().isEmpty()) {
            return;
        }

        Map<String, Object> safeParams = params != null ? params : Map.of();

        for (ThingModel.ParamSpec param : spec.inputs()) {
            Object val = safeParams.get(param.identifier());
            if (val == null) {
                if (Boolean.TRUE.equals(param.required())) {
                    throw new IllegalArgumentException("缺少必填参数: " + param.identifier());
                }
                continue;
            }
            validateParamValue(param, val);
        }
    }

    private void validateParamValue(ThingModel.ParamSpec param, Object val) {
        String type = param.dataType() != null ? param.dataType().toLowerCase() : "string";
        switch (type) {
            case "int", "long" -> {
                if (!(val instanceof Number num) || (num.doubleValue() != Math.floor(num.doubleValue()))) {
                    throw new IllegalArgumentException("参数 " + param.identifier() + " 必须为整数");
                }
                checkRange(param, num.doubleValue());
            }
            case "double" -> {
                if (!(val instanceof Number num)) {
                    throw new IllegalArgumentException("参数 " + param.identifier() + " 必须为数值");
                }
                checkRange(param, num.doubleValue());
            }
            case "bool" -> {
                if (!(val instanceof Boolean)) {
                    throw new IllegalArgumentException("参数 " + param.identifier() + " 必须为布尔值");
                }
            }
            case "enum" -> {
                String strVal = val.toString();
                List<String> allowed = param.enumValues();
                if (allowed != null && !allowed.isEmpty() && !allowed.contains(strVal)) {
                    throw new IllegalArgumentException("参数 " + param.identifier() + " 值不合法，允许值: " + allowed);
                }
            }
            case "array" -> {
                if (!(val instanceof Collection<?>)) {
                    throw new IllegalArgumentException("参数 " + param.identifier() + " 必须为数组");
                }
            }
            case "string" -> {
                if (!(val instanceof String)) {
                    throw new IllegalArgumentException("参数 " + param.identifier() + " 必须为字符串");
                }
            }
            default -> {
                // struct 等复合类型放行
            }
        }
    }

    private void checkRange(ThingModel.ParamSpec param, double value) {
        if (param.min() != null && value < param.min()) {
            throw new IllegalArgumentException("参数 " + param.identifier() + " 不能小于 " + param.min());
        }
        if (param.max() != null && value > param.max()) {
            throw new IllegalArgumentException("参数 " + param.identifier() + " 不能大于 " + param.max());
        }
    }
}
