package com.iot.edge.northbound;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hivemq.client.mqtt.datatypes.MqttQos;
import com.hivemq.client.mqtt.mqtt5.Mqtt5AsyncClient;
import com.hivemq.client.mqtt.mqtt5.Mqtt5Client;
import com.hivemq.client.mqtt.mqtt5.message.publish.Mqtt5Publish;
import com.iot.edge.EdgeConfig;
import com.iot.edge.driver.SouthboundDriver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 边缘网关北向 MQTT 5.0 代理客户端
 * 仅使用 1 个网关账号连接云端 VerneMQ，代管旗下所有子设备的标准物模型上报与指令转发。
 */
public class CloudMqttProxy {

    private static final Logger log = LoggerFactory.getLogger(CloudMqttProxy.class);

    private static final long GATEWAY_HEARTBEAT_INTERVAL_SECONDS = 60L;

    private final EdgeConfig config;
    private final ObjectMapper objectMapper;
    private final Map<String, SouthboundDriver> drivers = new ConcurrentHashMap<>();
    private final AtomicBoolean heartbeatStarted = new AtomicBoolean(false);
    private final ScheduledExecutorService heartbeatScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "edge-gateway-heartbeat");
        t.setDaemon(true);
        return t;
    });
    private Mqtt5AsyncClient client;

    public CloudMqttProxy(EdgeConfig config, ObjectMapper objectMapper) {
        this.config = config;
        this.objectMapper = objectMapper;
    }

    public void registerDriver(SouthboundDriver driver) {
        drivers.put(driver.deviceId(), driver);
    }

    public void connect() {
        EdgeConfig.GatewayInfo gw = config.gateway();
        String gwStatusTopic = "sys/" + gw.productKey() + "/" + gw.deviceKey() + "/thing/status";

        this.client = Mqtt5Client.builder()
                .identifier(gw.deviceId())
                .serverHost(config.cloud().mqttHost())
                .serverPort(config.cloud().mqttPort())
                .automaticReconnectWithDefaultConfig()
                .addConnectedListener(ctx -> {
                    log.info("Edge gateway connected to cloud VerneMQ as {}", gw.deviceId());
                    publishRaw(gwStatusTopic, 1, true, Map.of("online", true, "role", "edge_gateway"));
                    subscribeSubDeviceServices();
                    startGatewayHeartbeat(gwStatusTopic);
                })
                .addDisconnectedListener(ctx ->
                        log.warn("Edge gateway disconnected from VerneMQ: {}", ctx.getCause().getMessage()))
                .buildAsync();

        String authUser = (config.cloud().mqttUsername() != null && !config.cloud().mqttUsername().isBlank())
                ? config.cloud().mqttUsername()
                : gw.productKey() + "&" + gw.deviceKey();
        String authPass = (config.cloud().mqttUsername() != null && !config.cloud().mqttUsername().isBlank())
                ? (config.cloud().mqttPassword() != null ? config.cloud().mqttPassword() : "")
                : gw.deviceSecret();

        this.client.connectWith()
                .simpleAuth()
                .username(authUser)
                .password(authPass.getBytes(StandardCharsets.UTF_8))
                .applySimpleAuth()
                .willPublish()
                .topic(gwStatusTopic)
                .qos(MqttQos.AT_LEAST_ONCE)
                .retain(true)
                .payload("{\"online\":false,\"reason\":\"edge_lwt\"}".getBytes(StandardCharsets.UTF_8))
                .applyWillPublish()
                .cleanStart(true)
                .keepAlive(60)
                .send()
                .join();
    }

    private void startGatewayHeartbeat(String gwStatusTopic) {
        if (!heartbeatStarted.compareAndSet(false, true)) {
            return;
        }
        heartbeatScheduler.scheduleAtFixedRate(() -> {
            if (client != null && client.getState().isConnected()) {
                publishRaw(gwStatusTopic, 1, false, Map.of(
                        "online", true,
                        "role", "edge_gateway",
                        "reason", "gateway_heartbeat"
                ));
            }
        }, GATEWAY_HEARTBEAT_INTERVAL_SECONDS, GATEWAY_HEARTBEAT_INTERVAL_SECONDS, TimeUnit.SECONDS);
    }

    private void subscribeSubDeviceServices() {
        for (EdgeConfig.SubDeviceConfig sub : config.subDevices()) {
            String topic = "sys/" + sub.productKey() + "/" + sub.deviceKey() + "/thing/service/+/invoke";
            client.subscribeWith()
                    .topicFilter(topic)
                    .qos(MqttQos.AT_LEAST_ONCE)
                    .callback(this::onServiceInvoke)
                    .send()
                    .whenComplete((ack, err) -> {
                        if (err != null) {
                            log.error("Failed to subscribe {}: {}", topic, err.getMessage());
                        } else {
                            log.info("Proxy subscribed sub-device service topic: {}", topic);
                        }
                    });
        }
    }

    private void onServiceInvoke(Mqtt5Publish publish) {
        String topic = publish.getTopic().toString();
        try {
            // sys/{productKey}/{deviceKey}/thing/service/{serviceId}/invoke
            String[] parts = topic.split("/");
            if (parts.length < 7) {
                return;
            }
            String productKey = parts[1];
            String deviceKey = parts[2];
            String serviceId = parts[5];
            String deviceId = productKey + ":" + deviceKey;

            JsonNode root = objectMapper.readTree(publish.getPayloadAsBytes());
            String reqId = root.path("req_id").asText("");
            JsonNode params = root.path("params");

            SouthboundDriver driver = drivers.get(deviceId);
            Map<String, Object> reply = new LinkedHashMap<>();
            reply.put("req_id", reqId);
            reply.put("service", serviceId);

            if (driver == null) {
                reply.put("ok", false);
                reply.put("err", "sub_device_driver_not_found");
            } else {
                Map<String, Object> result = driver.invokeService(reqId, serviceId, params);
                reply.putAll(result);
            }

            String replyTopic = "sys/" + productKey + "/" + deviceKey + "/thing/service/" + serviceId + "/reply";
            publishRaw(replyTopic, 1, false, reply);
        } catch (Exception e) {
            log.error("Failed to dispatch service invoke on topic={}: {}", topic, e.getMessage());
        }
    }

    public void publishSubDevice(String productKey, String deviceKey, String topicSuffix, int qos, Map<String, Object> body) {
        String topic = "sys/" + productKey + "/" + deviceKey + "/" + topicSuffix;
        publishRaw(topic, qos, false, body);
    }

    public void publishSubDeviceStatus(String productKey, String deviceKey, boolean online, String reason) {
        String topic = "sys/" + productKey + "/" + deviceKey + "/thing/status";
        publishRaw(topic, 1, true, Map.of("online", online, "reason", reason));
    }

    private void publishRaw(String topic, int qos, boolean retain, Object payloadObj) {
        if (client == null || !client.getState().isConnected()) {
            log.debug("Skip publish while cloud MQTT disconnected: {}", topic);
            return;
        }
        try {
            byte[] bytes = objectMapper.writeValueAsBytes(payloadObj);
            MqttQos mqttQos = qos == 0 ? MqttQos.AT_MOST_ONCE : MqttQos.AT_LEAST_ONCE;
            client.publishWith()
                    .topic(topic)
                    .qos(mqttQos)
                    .retain(retain)
                    .payload(bytes)
                    .send();
        } catch (Exception e) {
            log.error("Failed to publish topic={}: {}", topic, e.getMessage());
        }
    }
}
