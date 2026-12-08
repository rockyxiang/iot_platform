package com.iot.platform.thing;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.iot.platform.codec.StandardTslCodec;
import com.iot.platform.mqtt.MqttTopicConstants;
import com.iot.platform.thing.model.ThingMessage;
import com.iot.platform.thing.model.ThingModel;
import com.iot.platform.thing.model.ThingModelValidator;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ThingPlatformTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final ThingModelValidator validator = new ThingModelValidator();
    private final StandardTslCodec standardCodec = new StandardTslCodec(objectMapper);

    @Test
    void shouldValidateServiceInputsAgainstTslConstraints() {
        ThingModel tsl = new ThingModel(
                "1.0",
                List.of(),
                List.of(),
                List.of(
                        new ThingModel.ServiceSpec("set_gps", "修改GPS周期", List.of(
                                new ThingModel.ParamSpec("interval_ms", "int", true, 100.0, 600000.0, null)
                        ), List.of()),
                        new ThingModel.ServiceSpec("set_ip_mode", "切换IP模式", List.of(
                                new ThingModel.ParamSpec("mode", "enum", true, null, null, List.of("dhcp", "static"))
                        ), List.of())
                )
        );

        validator.validateServiceInputs(tsl, "set_gps", Map.of("interval_ms", 10000));
        validator.validateServiceInputs(tsl, "set_ip_mode", Map.of("mode", "dhcp"));

        assertThatThrownBy(() -> validator.validateServiceInputs(tsl, "set_gps", Map.of("interval_ms", 50)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("不能小于");

        assertThatThrownBy(() -> validator.validateServiceInputs(tsl, "set_ip_mode", Map.of("mode", "auto")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("允许值");
    }

    @Test
    void shouldDecodeStandardTslEventFromEdgeGateway() {
        String topic = "sys/esp32_rid_detector/866123456789012/thing/event/rid_detected/post";
        String json = """
                {
                  "level": "INFO",
                  "params": {
                    "drone_key": "1581F8HGX261H00A1CJ1",
                    "standard": "GB 46750-2025",
                    "weight_class": "轻型"
                  }
                }
                """;
        List<ThingMessage> msgs = standardCodec.decode(topic, json.getBytes(StandardCharsets.UTF_8));
        assertThat(msgs).hasSize(1);
        ThingMessage.EventPost event = (ThingMessage.EventPost) msgs.get(0);
        assertThat(event.eventId()).isEqualTo("rid_detected");
        assertThat(event.data().get("weight_class")).isEqualTo("轻型");
    }

    @Test
    void shouldEncodeStandardServiceInvokeAndParseTopic() {
        StandardTslCodec.EncodedCommand encoded = standardCodec.encodeServiceInvoke(
                "esp32_rid_detector", "866123456789012", "req-001", "set_gps", Map.of("interval_ms", 10000)
        );
        assertThat(encoded.topic())
                .isEqualTo("sys/esp32_rid_detector/866123456789012/thing/service/set_gps/invoke");
        assertThat(new String(encoded.payload(), StandardCharsets.UTF_8))
                .contains("\"req_id\":\"req-001\"")
                .contains("\"service\":\"set_gps\"")
                .contains("\"interval_ms\":10000");

        MqttTopicConstants.ParsedTopic parsed = MqttTopicConstants.parse(encoded.topic());
        assertThat(parsed).isNotNull();
        assertThat(parsed.deviceId()).isEqualTo("esp32_rid_detector:866123456789012");
    }
}
