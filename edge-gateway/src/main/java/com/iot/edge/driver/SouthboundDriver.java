package com.iot.edge.driver;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.Map;

/**
 * 边缘侧南向驱动接口（未来新增 Modbus / 雷达 / 串口设备只需在边缘侧实现此接口）
 */
public interface SouthboundDriver {

    String deviceId();

    void start();

    void stop();

    /**
     * 执行云端转发下来的标准物模型服务调用，返回执行结果 Map
     */
    Map<String, Object> invokeService(String reqId, String serviceId, JsonNode params);
}
