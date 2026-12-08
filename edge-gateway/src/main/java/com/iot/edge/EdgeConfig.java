package com.iot.edge;

import java.util.List;

public record EdgeConfig(
        GatewayInfo gateway,
        CloudInfo cloud,
        List<SubDeviceConfig> subDevices
) {
    public record GatewayInfo(
            String productKey,
            String deviceKey,
            String deviceSecret
    ) {
        public String deviceId() {
            return productKey + ":" + deviceKey;
        }
    }

    public record CloudInfo(
            String mqttHost,
            int mqttPort,
            String mqttUsername,
            String mqttPassword
    ) {
    }

    public record SubDeviceConfig(
            String productKey,
            String deviceKey,
            String driver,
            String host,
            int dataPort,
            int controlPort
    ) {
        public String deviceId() {
            return productKey + ":" + deviceKey;
        }
    }
}
