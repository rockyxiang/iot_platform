package com.iot.platform.mqtt;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.iot.platform.codec.StandardTslCodec;
import com.iot.platform.config.MqttProperties;
import com.iot.platform.thing.engine.ThingEngineService;
import com.iot.platform.thing.engine.ThingEventBroadcast;
import com.iot.platform.thing.model.ThingMessage;
import com.iot.platform.thing.model.ThingModelValidator;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.Timestamp;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MqttOfflineHandlingTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    @SuppressWarnings("unchecked")
    void shouldResolveCustomClientIdOnOfflineWebhookViaRegisterMapping() throws Exception {
        MqttProperties properties = new MqttProperties();
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        ThingEngineService thingEngine = mock(ThingEngineService.class);
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);

        when(jdbcTemplate.queryForList(anyString(), eq(String.class), eq("esp32_rid_detector"), eq("866123456789012")))
                .thenReturn(List.of("secret123"));

        MqttWebhookController controller = new MqttWebhookController(
                properties, jdbcTemplate, thingEngine, redisTemplate
        );

        JsonNode registerBody = objectMapper.readTree("""
                {
                  "client_id": "esp32-c3-aabbcc",
                  "username": "esp32_rid_detector&866123456789012",
                  "password": "secret123"
                }
                """);
        Map<String, Object> registerResp = controller.authOnRegister(registerBody);
        assertThat(registerResp).containsEntry("result", "ok");
        verify(thingEngine).handleOnline("esp32_rid_detector", "866123456789012", "vernemq_connect");

        JsonNode offlineBody = objectMapper.readTree("""
                {
                  "client_id": "esp32-c3-aabbcc",
                  "mountpoint": ""
                }
                """);
        controller.onClientOffline(offlineBody);

        verify(thingEngine).handleOffline("esp32_rid_detector", "866123456789012", "vernemq_offline");
        verify(redisTemplate).delete("iot:mqtt:client:esp32-c3-aabbcc");
    }

    @Test
    void shouldFallbackToColonClientIdOnOfflineWebhook() throws Exception {
        MqttProperties properties = new MqttProperties();
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        ThingEngineService thingEngine = mock(ThingEngineService.class);

        MqttWebhookController controller = new MqttWebhookController(
                properties, jdbcTemplate, thingEngine, null
        );

        JsonNode offlineBody = objectMapper.readTree("""
                {
                  "client_id": "esp32_rid_detector:866123456789012"
                }
                """);
        controller.onClientOffline(offlineBody);

        verify(thingEngine).handleOffline("esp32_rid_detector", "866123456789012", "vernemq_offline");
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldSweepStaleOnlineDevicesAndAvoidDuplicateOfflineBroadcast() {
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);
        MqttProperties properties = new MqttProperties();
        properties.setOfflineTimeoutSeconds(180L);

        ThingEngineService service = new ThingEngineService(
                jdbcTemplate,
                redisTemplate,
                objectMapper,
                new StandardTslCodec(objectMapper),
                new ThingModelValidator(),
                publisher,
                null,
                properties
        );

        ThingMessage.DeviceContext staleCtx = new ThingMessage.DeviceContext(
                "tenant_demo", "proj_low_altitude", "esp32_rid_detector", "866123456789012", "DIRECT", null
        );
        when(jdbcTemplate.query(contains("WHERE d.online_status = TRUE"), any(RowMapper.class), any(Timestamp.class)))
                .thenReturn(List.of(staleCtx));

        // First sweep transitions online -> offline; second sweep sees 0 rows changed
        when(jdbcTemplate.update(contains("SET online_status = FALSE"), eq("esp32_rid_detector:866123456789012")))
                .thenReturn(1)
                .thenReturn(0);
        when(jdbcTemplate.update(contains("INSERT INTO iot_event_logs"), any(), any(), any(), any(), any(), any()))
                .thenReturn(1);

        int firstOfflined = service.sweepStaleOnlineDevices();
        int secondOfflined = service.sweepStaleOnlineDevices();

        assertThat(firstOfflined).isEqualTo(1);
        assertThat(secondOfflined).isEqualTo(0);

        ArgumentCaptor<ThingEventBroadcast> captor = ArgumentCaptor.forClass(ThingEventBroadcast.class);
        verify(publisher, times(1)).publishEvent(captor.capture());
        assertThat(captor.getValue().message()).isInstanceOf(ThingMessage.StatusChange.class);
        ThingMessage.StatusChange status = (ThingMessage.StatusChange) captor.getValue().message();
        assertThat(status.online()).isFalse();
        assertThat(status.reason()).isEqualTo("heartbeat_timeout");
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldCascadeOfflineToSubDevicesWhenGatewayOffline() {
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);
        MqttProperties properties = new MqttProperties();

        ThingEngineService service = new ThingEngineService(
                jdbcTemplate,
                redisTemplate,
                objectMapper,
                new StandardTslCodec(objectMapper),
                new ThingModelValidator(),
                publisher,
                null,
                properties
        );

        ThingMessage.DeviceContext gwCtx = new ThingMessage.DeviceContext(
                "tenant_demo", "proj_low_altitude", "edge_gateway_box", "gw-site-01", "GATEWAY", null
        );
        ThingMessage.DeviceContext subCtx = new ThingMessage.DeviceContext(
                "tenant_demo", "proj_low_altitude", "esp32_rid_detector", "866123456789012",
                "SUB_DEVICE", "edge_gateway_box:gw-site-01"
        );

        when(jdbcTemplate.query(contains("WHERE d.product_key = ? AND d.device_key = ?"), any(RowMapper.class),
                eq("edge_gateway_box"), eq("gw-site-01")))
                .thenReturn(List.of(gwCtx));
        when(jdbcTemplate.query(contains("WHERE d.parent_device_id = ?"), any(RowMapper.class),
                eq("edge_gateway_box:gw-site-01")))
                .thenReturn(List.of(subCtx));
        when(jdbcTemplate.update(contains("SET online_status = FALSE"), anyString())).thenReturn(1);
        when(jdbcTemplate.update(contains("INSERT INTO iot_event_logs"), any(), any(), any(), any(), any(), any()))
                .thenReturn(1);

        service.handleOffline("edge_gateway_box", "gw-site-01", "vernemq_offline");

        ArgumentCaptor<ThingEventBroadcast> captor = ArgumentCaptor.forClass(ThingEventBroadcast.class);
        verify(publisher, times(2)).publishEvent(captor.capture());
        List<ThingEventBroadcast> broadcasts = captor.getAllValues();
        assertThat(broadcasts.get(0).device().deviceId()).isEqualTo("edge_gateway_box:gw-site-01");
        assertThat(broadcasts.get(1).device().deviceId()).isEqualTo("esp32_rid_detector:866123456789012");
        ThingMessage.StatusChange subStatus = (ThingMessage.StatusChange) broadcasts.get(1).message();
        assertThat(subStatus.reason()).isEqualTo("gateway_offline:gw-site-01");
        verify(jdbcTemplate, never()).update(contains("SET online_status = TRUE"), any(), any());
    }
}
