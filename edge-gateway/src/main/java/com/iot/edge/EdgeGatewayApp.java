package com.iot.edge;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.iot.edge.driver.Esp32TcpDriver;
import com.iot.edge.driver.SouthboundDriver;
import com.iot.edge.northbound.CloudMqttProxy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;

/**
 * 边缘计算网关主入口：加载配置 -> 连接云端 VerneMQ -> 启动南向设备驱动与协议解码
 */
public class EdgeGatewayApp {

    private static final Logger log = LoggerFactory.getLogger(EdgeGatewayApp.class);

    public static void main(String[] args) throws Exception {
        ObjectMapper yamlMapper = new ObjectMapper(new YAMLFactory());
        EdgeConfig config = loadConfig(yamlMapper, args.length > 0 ? args[0] : null);

        ObjectMapper jsonMapper = new ObjectMapper();
        CloudMqttProxy cloudProxy = new CloudMqttProxy(config, jsonMapper);

        List<SouthboundDriver> drivers = new ArrayList<>();
        for (EdgeConfig.SubDeviceConfig sub : config.subDevices()) {
            if ("esp32_tcp".equalsIgnoreCase(sub.driver())) {
                SouthboundDriver driver = new Esp32TcpDriver(sub, cloudProxy, jsonMapper);
                cloudProxy.registerDriver(driver);
                drivers.add(driver);
            } else {
                log.warn("Unknown southbound driver '{}' for device {}", sub.driver(), sub.deviceId());
            }
        }

        cloudProxy.connect();
        drivers.forEach(SouthboundDriver::start);

        log.info("Edge Gateway [{}] started with {} southbound driver(s).", config.gateway().deviceId(), drivers.size());
        CountDownLatch latch = new CountDownLatch(1);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            drivers.forEach(SouthboundDriver::stop);
            latch.countDown();
        }));
        latch.await();
    }

    private static EdgeConfig loadConfig(ObjectMapper yamlMapper, String externalPath) throws Exception {
        if (externalPath != null && !externalPath.isBlank()) {
            return yamlMapper.readValue(new File(externalPath), EdgeConfig.class);
        }
        try (InputStream is = EdgeGatewayApp.class.getResourceAsStream("/edge-config.yml")) {
            if (is == null) {
                throw new IllegalStateException("未找到默认配置文件 edge-config.yml");
            }
            return yamlMapper.readValue(is, EdgeConfig.class);
        }
    }
}
