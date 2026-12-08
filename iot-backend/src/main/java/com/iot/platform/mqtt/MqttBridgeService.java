package com.iot.platform.mqtt;

import com.hivemq.client.mqtt.datatypes.MqttQos;
import com.hivemq.client.mqtt.mqtt5.Mqtt5AsyncClient;
import com.hivemq.client.mqtt.mqtt5.Mqtt5Client;
import com.hivemq.client.mqtt.mqtt5.message.publish.Mqtt5Publish;
import com.iot.platform.config.MqttProperties;
import com.iot.platform.thing.engine.ThingEngineService;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;

/**
 * VerneMQ 云端接入桥接服务（只订阅标准物模型 Topic，私有协议已在边缘侧解码）
 */
@Service
public class MqttBridgeService {

    private static final Logger log = LoggerFactory.getLogger(MqttBridgeService.class);

    private final MqttProperties properties;
    private final ThingEngineService thingEngine;

    private Mqtt5AsyncClient client;

    public MqttBridgeService(MqttProperties properties, ThingEngineService thingEngine) {
        this.properties = properties;
        this.thingEngine = thingEngine;
    }

    // VerneMQ calls back into this application during the MQTT handshake.
    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        if (!properties.isEnabled()) {
            log.info("MQTT bridge is disabled by configuration.");
            return;
        }

        this.client = Mqtt5Client.builder()
                .identifier(properties.getClientId())
                .serverHost(properties.getHost())
                .serverPort(properties.getPort())
                .automaticReconnectWithDefaultConfig()
                .addConnectedListener(ctx -> {
                    log.info("Connected to VerneMQ at {}:{} as {}",
                            properties.getHost(), properties.getPort(), properties.getClientId());
                    subscribeStandardTopics();
                })
                .addDisconnectedListener(ctx -> log.warn("Disconnected from VerneMQ: {}", ctx.getCause().getMessage()))
                .buildAsync();

        this.client.connectWith()
                .simpleAuth()
                .username(properties.getUsername())
                .password(properties.getPassword().getBytes(StandardCharsets.UTF_8))
                .applySimpleAuth()
                .cleanStart(true)
                .keepAlive(60)
                .send()
                .whenComplete((ack, err) -> {
                    if (err != null) {
                        log.error("Initial VerneMQ connection failed (auto-reconnect enabled): {}", err.getMessage());
                    }
                });
    }

    private void subscribeStandardTopics() {
        String group = properties.getShareGroup();

        subscribe(MqttTopicConstants.sharedSysWildcard(group, "property/post"), MqttQos.AT_LEAST_ONCE);
        subscribe(MqttTopicConstants.sharedSysWildcard(group, "event/+/post"), MqttQos.AT_MOST_ONCE);
        subscribe(MqttTopicConstants.sharedSysWildcard(group, "status"), MqttQos.AT_LEAST_ONCE);
        subscribe(MqttTopicConstants.serviceReplyWildcard(), MqttQos.AT_LEAST_ONCE);
    }

    private void subscribe(String topicFilter, MqttQos qos) {
        client.subscribeWith()
                .topicFilter(topicFilter)
                .qos(qos)
                .callback(this::onMessage)
                .send()
                .whenComplete((ack, err) -> {
                    if (err != null) {
                        log.error("Subscribe failed {}: {}", topicFilter, err.getMessage());
                    } else {
                        log.info("Subscribed standard topic {} (QoS={})", topicFilter, qos.getCode());
                    }
                });
    }

    public void publish(String topic, byte[] payload) {
        if (client == null || !client.getState().isConnected()) {
            throw new IllegalStateException("MQTT 未连接到 VerneMQ Broker");
        }
        client.publishWith()
                .topic(topic)
                .qos(MqttQos.AT_LEAST_ONCE)
                .payload(payload)
                .send()
                .join();
    }

    private void onMessage(Mqtt5Publish publish) {
        String topic = publish.getTopic().toString();
        MqttTopicConstants.ParsedTopic parsed = MqttTopicConstants.parse(topic);
        if (parsed == null) {
            return;
        }
        thingEngine.ingestUpstream(parsed.productKey(), parsed.deviceKey(), topic, publish.getPayloadAsBytes());
    }

    @PreDestroy
    public void shutdown() {
        if (client != null) {
            client.disconnect();
        }
    }
}
