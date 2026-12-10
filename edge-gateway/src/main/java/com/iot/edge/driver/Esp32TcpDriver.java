package com.iot.edge.driver;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iot.edge.EdgeConfig;
import com.iot.edge.northbound.CloudMqttProxy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;

/**
 * ESP32-S3/C3 边缘侧南向驱动（零固件改动对接）
 * - 数据通道：TCP 长连接设备本地数据口 (默认 8888)，按行接收原始 GPS/RID JSON，就地解码为标准物模型推云端
 * - 控制通道：设备级互斥锁串行短连 TCP 控制口 (默认 8889)，避免触发最多 2 并发连接限制，校验 <= 768 字节
 */
public class Esp32TcpDriver implements SouthboundDriver {

    private static final Logger log = LoggerFactory.getLogger(Esp32TcpDriver.class);
    private static final int MAX_CMD_BYTES = 768;
    private static final int DATA_READ_TIMEOUT_MS = 90_000;

    private final EdgeConfig.SubDeviceConfig subConfig;
    private final CloudMqttProxy cloudProxy;
    private final ObjectMapper objectMapper;
    private final Esp32ProtocolDecoder decoder;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final ReentrantLock controlLock = new ReentrantLock();
    private Thread dataThread;

    public Esp32TcpDriver(
            EdgeConfig.SubDeviceConfig subConfig,
            CloudMqttProxy cloudProxy,
            ObjectMapper objectMapper
    ) {
        this.subConfig = subConfig;
        this.cloudProxy = cloudProxy;
        this.objectMapper = objectMapper;
        this.decoder = new Esp32ProtocolDecoder(objectMapper);
    }

    @Override
    public String deviceId() {
        return subConfig.deviceId();
    }

    @Override
    public void start() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        dataThread = new Thread(this::dataLoop, "esp32-data-" + subConfig.deviceKey());
        dataThread.setDaemon(true);
        dataThread.start();
    }

    @Override
    public void stop() {
        running.set(false);
        if (dataThread != null) {
            dataThread.interrupt();
        }
    }

    private void dataLoop() {
        while (running.get()) {
            try (Socket socket = new Socket()) {
                log.info("Connecting to ESP32 data port {}:{} ({})",
                        subConfig.host(), subConfig.dataPort(), subConfig.deviceKey());
                socket.connect(new InetSocketAddress(subConfig.host(), subConfig.dataPort()), 5000);
                socket.setKeepAlive(true);
                socket.setSoTimeout(DATA_READ_TIMEOUT_MS);
                cloudProxy.publishSubDeviceStatus(subConfig.productKey(), subConfig.deviceKey(), true, "tcp_8888_connected");

                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while (running.get() && (line = reader.readLine()) != null) {
                        if (line.isBlank()) {
                            continue;
                        }
                        List<Esp32ProtocolDecoder.CloudPublishFrame> frames =
                                decoder.decodeLine(subConfig.deviceKey(), line);
                        for (Esp32ProtocolDecoder.CloudPublishFrame frame : frames) {
                            cloudProxy.publishSubDevice(
                                    subConfig.productKey(), subConfig.deviceKey(),
                                    frame.topicSuffix(), frame.qos(), frame.body()
                            );
                        }
                    }
                }
            } catch (SocketTimeoutException te) {
                log.warn("ESP32 {} data port read timed out after {}ms (device may have lost power)",
                        subConfig.deviceKey(), DATA_READ_TIMEOUT_MS);
            } catch (Exception e) {
                log.warn("ESP32 {} data connection error: {}", subConfig.deviceKey(), e.getMessage());
            }

            cloudProxy.publishSubDeviceStatus(subConfig.productKey(), subConfig.deviceKey(), false, "tcp_8888_disconnected");
            try {
                Thread.sleep(3000);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                break;
            }
        }
    }

    @Override
    public Map<String, Object> invokeService(String reqId, String serviceId, JsonNode params) {
        controlLock.lock();
        try {
            ObjectNode cmdJson = objectMapper.createObjectNode();
            cmdJson.put("cmd", serviceId);
            if (params != null && params.isObject()) {
                params.fields().forEachRemaining(entry -> cmdJson.set(entry.getKey(), entry.getValue()));
            }

            String line = objectMapper.writeValueAsString(cmdJson);
            if (line.getBytes(StandardCharsets.UTF_8).length > MAX_CMD_BYTES) {
                return Map.of("ok", false, "err", "command_exceeds_768_bytes");
            }

            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress(subConfig.host(), subConfig.controlPort()), 3000);
                socket.setSoTimeout(4000);

                BufferedWriter writer = new BufferedWriter(
                        new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
                BufferedReader reader = new BufferedReader(
                        new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));

                writer.write(line);
                writer.write("\n");
                writer.flush();

                String respLine = reader.readLine();
                if (respLine == null || respLine.isBlank()) {
                    return Map.of("ok", false, "err", "empty_response_from_8889");
                }
                Map<String, Object> respMap = objectMapper.readValue(respLine, new TypeReference<>() {});
                Map<String, Object> result = new LinkedHashMap<>(respMap);
                result.putIfAbsent("ok", true);
                return result;
            }
        } catch (Exception e) {
            log.error("ESP32 {} control port 8889 error: {}", subConfig.deviceKey(), e.getMessage());
            return Map.of("ok", false, "err", e.getMessage());
        } finally {
            controlLock.unlock();
        }
    }
}
