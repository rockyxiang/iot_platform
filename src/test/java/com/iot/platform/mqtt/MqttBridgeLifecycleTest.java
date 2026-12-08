package com.iot.platform.mqtt;

import com.iot.platform.config.MqttProperties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MqttBridgeLifecycleTest {
    @Test
    void startsOnlyAfterApplicationReady() {
        var properties = new MqttProperties() {
            int checks;

            @Override
            public boolean isEnabled() {
                checks++;
                return false;
            }
        };
        try (var context = new AnnotationConfigApplicationContext()) {
            context.registerBean(MqttBridgeService.class,
                    () -> new MqttBridgeService(properties, null));
            context.refresh();
            assertEquals(0, properties.checks);
            context.publishEvent(new ApplicationReadyEvent(new SpringApplication(MqttBridgeService.class),
                    new String[0], context, Duration.ZERO));
            assertEquals(1, properties.checks);
        }
    }
}
