/**
 * ESP32-S3/C3 侦测终端标准物模型（TSL v1.0）ESP-IDF esp_mqtt 实现
 *
 * 依赖组件（CMakeLists.txt）：
 *   idf_component_register(SRCS "device_simulator.c"
 *                          INCLUDE_DIRS "."
 *                          REQUIRES mqtt json esp_timer)
 *
 * 使用示例（在 Wi-Fi / 以太网 / 4G 就绪并获取 IP 后调用）：
 *   #include "esp_err.h"
 *   esp_err_t device_simulator_start(void);
 *   void device_simulator_stop(void);
 *
 *   void app_main(void) {
 *       // ... 初始化 NVS / netif / event_loop 并完成联网 ...
 *       ESP_ERROR_CHECK(device_simulator_start());
 *   }
 */

#include <inttypes.h>
#include <math.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/time.h>
#include <time.h>

#include "freertos/FreeRTOS.h"
#include "freertos/event_groups.h"
#include "freertos/semphr.h"
#include "freertos/task.h"

#include "cJSON.h"
#include "esp_err.h"
#include "esp_idf_version.h"
#include "esp_log.h"
#include "esp_system.h"
#include "esp_timer.h"
#include "mqtt_client.h"

#ifndef M_PI
#define M_PI 3.14159265358979323846
#endif

/* ================= 可覆写配置宏 ================= */
#ifndef IOT_MQTT_HOST
#define IOT_MQTT_HOST "120.236.3.246"
#endif

#ifndef IOT_MQTT_PORT
#define IOT_MQTT_PORT 51883
#endif

#ifndef IOT_PRODUCT_KEY
#define IOT_PRODUCT_KEY "esp32_rid_detector"
#endif

#ifndef IOT_DEVICE_KEY
#define IOT_DEVICE_KEY "10002"
#endif

#ifndef IOT_DEVICE_SECRET
#define IOT_DEVICE_SECRET "12345678"
#endif

#ifndef IOT_REPORT_INTERVAL_MS
#define IOT_REPORT_INTERVAL_MS 1000
#endif

#ifndef IOT_REPORT_COUNT
#define IOT_REPORT_COUNT 0 /* 0 表示持续上报 */
#endif

#ifndef IOT_SEND_FAULT_ON_BOOT
#define IOT_SEND_FAULT_ON_BOOT 0
#endif

#ifndef IOT_REBOOT_ENABLE
#define IOT_REBOOT_ENABLE 0 /* 硬件联调需要真实重启时置 1 */
#endif

#ifndef IOT_SIM_TASK_STACK_SIZE
#define IOT_SIM_TASK_STACK_SIZE 6144
#endif

#ifndef IOT_SIM_TASK_PRIO
#define IOT_SIM_TASK_PRIO 5
#endif

#define MQTT_CONNECTED_BIT BIT0
#define MAX_RX_PAYLOAD_LEN 16384U

static const char *TAG = "iot_dev_sim";
static const char *WILL_PAYLOAD = "{\"online\":false,\"reason\":\"lwt\"}";

typedef struct {
    esp_mqtt_client_handle_t client;
    EventGroupHandle_t events;
    SemaphoreHandle_t state_lock;
    TaskHandle_t report_task;
    volatile bool stop_requested;
    int gps_interval_ms;
    int64_t boot_ms;

    char broker_uri[128];
    char client_id[160];
    char username[160];
    char status_topic[192];
    char prop_post_topic[192];
    char rid_event_topic[192];
    char fault_event_topic[192];
    char service_invoke_sub[192];

    char rx_topic[256];
    char *rx_buf;
    size_t rx_total_len;
} sim_app_t;

static sim_app_t s_app;

static int64_t monotonic_ms(void) {
    return esp_timer_get_time() / 1000LL;
}

static int64_t realtime_ms(void) {
    struct timeval tv;
    gettimeofday(&tv, NULL);
    return (int64_t)tv.tv_sec * 1000LL + (int64_t)(tv.tv_usec / 1000LL);
}

static void extract_service_from_topic(const char *topic, char *out, size_t out_sz) {
    if (out_sz == 0) {
        return;
    }
    const char *marker = "/thing/service/";
    const char *p = strstr(topic, marker);
    if (!p) {
        out[0] = '\0';
        return;
    }
    p += strlen(marker);
    const char *end = strstr(p, "/invoke");
    size_t len = end ? (size_t)(end - p) : strlen(p);
    if (len >= out_sz) {
        len = out_sz - 1;
    }
    memcpy(out, p, len);
    out[len] = '\0';
}

static void publish_online_and_init_props(sim_app_t *app) {
    const char *online_payload = "{\"online\":true,\"reason\":\"sim_boot\"}";
    esp_mqtt_client_publish(app->client, app->status_topic, online_payload, 0, 1, 0);

    int gps_interval = 60000;
    xSemaphoreTake(app->state_lock, portMAX_DELAY);
    gps_interval = app->gps_interval_ms;
    xSemaphoreGive(app->state_lock);

    int64_t uptime_s = (monotonic_ms() - app->boot_ms) / 1000LL;
    if (uptime_s < 0) {
        uptime_s = 0;
    }

    cJSON *root = cJSON_CreateObject();
    cJSON *params = cJSON_CreateObject();
    cJSON *cellular = cJSON_CreateObject();
    cJSON *health = cJSON_CreateObject();
    if (root && params && cellular && health) {
        cJSON_AddStringToObject(params, "firmware_version", "1.2.0");
        cJSON_AddStringToObject(params, "hardware_version", "ESP32-S3-V2");
        cJSON_AddNumberToObject(params, "gps_interval_ms", gps_interval);
        cJSON_AddStringToObject(params, "ip_mode", "dhcp");
        cJSON_AddStringToObject(params, "local_ip", "192.168.1.20");
        cJSON_AddNumberToObject(params, "local_data_port", 8888);
        cJSON_AddStringToObject(params, "mac_address", "02:11:22:33:44:55");

        cJSON_AddStringToObject(cellular, "imei", IOT_DEVICE_KEY);
        cJSON_AddNumberToObject(cellular, "csq", 24);
        cJSON_AddBoolToObject(cellular, "online", true);
        cJSON_AddItemToObject(params, "cellular_status", cellular);
        cellular = NULL;

        cJSON_AddStringToObject(health, "status", "normal");
        cJSON_AddStringToObject(health, "gps", "ok");
        cJSON_AddStringToObject(health, "cellular", "ok");
        cJSON_AddStringToObject(health, "wifi_sniffer", "ok");
        cJSON_AddStringToObject(health, "ble_sniffer", "ok");
        cJSON_AddItemToObject(params, "hardware_health", health);
        health = NULL;

        cJSON_AddNumberToObject(params, "uptime_s", (double)uptime_s);
        cJSON_AddItemToObject(root, "params", params);
        params = NULL;

        char *json_str = cJSON_PrintUnformatted(root);
        if (json_str) {
            esp_mqtt_client_publish(app->client, app->prop_post_topic, json_str, 0, 1, 0);
            cJSON_free(json_str);
        }
    }
    if (cellular) cJSON_Delete(cellular);
    if (health) cJSON_Delete(health);
    if (params) cJSON_Delete(params);
    if (root) cJSON_Delete(root);

    ESP_LOGI(TAG, "[%s:%s] Published online status & initial properties", IOT_PRODUCT_KEY, IOT_DEVICE_KEY);

#if IOT_SEND_FAULT_ON_BOOT
    const char *fault_payload =
        "{\"level\":\"ERROR\",\"params\":{\"module\":\"gps\","
        "\"code\":\"GPS_ANTENNA_OPEN\",\"message\":\"模拟 GPS 天线开路告警\"}}";
    esp_mqtt_client_publish(app->client, app->fault_event_topic, fault_payload, 0, 1, 0);
    ESP_LOGI(TAG, "[%s:%s] Published device_fault event", IOT_PRODUCT_KEY, IOT_DEVICE_KEY);
#endif
}

static void handle_service_invoke(sim_app_t *app, const char *topic, const char *payload) {
    cJSON *root = cJSON_Parse(payload);
    if (!root || !cJSON_IsObject(root)) {
        if (root) {
            cJSON_Delete(root);
        }
        return;
    }

    const char *req_id = "";
    cJSON *req_id_item = cJSON_GetObjectItemCaseSensitive(root, "req_id");
    if (cJSON_IsString(req_id_item) && req_id_item->valuestring) {
        req_id = req_id_item->valuestring;
    }

    char service_id[96] = {0};
    cJSON *svc_item = cJSON_GetObjectItemCaseSensitive(root, "service");
    if (cJSON_IsString(svc_item) && svc_item->valuestring && svc_item->valuestring[0] != '\0') {
        snprintf(service_id, sizeof(service_id), "%s", svc_item->valuestring);
    } else {
        extract_service_from_topic(topic, service_id, sizeof(service_id));
    }

    if (service_id[0] == '\0') {
        cJSON_Delete(root);
        return;
    }

    cJSON *params = cJSON_GetObjectItemCaseSensitive(root, "params");
    if (!cJSON_IsObject(params)) {
        params = NULL;
    }

    ESP_LOGI(TAG, "[%s:%s] Received service invoke on %s: %s",
             IOT_PRODUCT_KEY, IOT_DEVICE_KEY, topic, payload);

    bool trigger_reboot = false;
    int reboot_delay_ms = 500;

    cJSON *resp = cJSON_CreateObject();
    if (!resp) {
        cJSON_Delete(root);
        return;
    }
    cJSON_AddStringToObject(resp, "req_id", req_id);
    cJSON_AddBoolToObject(resp, "ok", true);

    if (strcmp(service_id, "set_gps") == 0) {
        cJSON *iv = params ? cJSON_GetObjectItemCaseSensitive(params, "interval_ms") : NULL;
        xSemaphoreTake(app->state_lock, portMAX_DELAY);
        if (cJSON_IsNumber(iv)) {
            app->gps_interval_ms = iv->valueint;
        }
        int cur = app->gps_interval_ms;
        xSemaphoreGive(app->state_lock);

        cJSON_AddNumberToObject(resp, "interval_ms", cur);
    } else if (strcmp(service_id, "get_info") == 0) {
        xSemaphoreTake(app->state_lock, portMAX_DELAY);
        int cur = app->gps_interval_ms;
        xSemaphoreGive(app->state_lock);

        cJSON_AddStringToObject(resp, "sn", IOT_DEVICE_KEY);
        cJSON_AddStringToObject(resp, "mac", "02:11:22:33:44:55");
        cJSON_AddStringToObject(resp, "firmware_version", "1.2.0");
        cJSON_AddStringToObject(resp, "ip_mode", "dhcp");
        cJSON_AddStringToObject(resp, "local_ip", "192.168.1.20");
        cJSON_AddNumberToObject(resp, "local_data_port", 8888);
        cJSON_AddNumberToObject(resp, "gps_interval_ms", cur);

        cJSON *push = cJSON_CreateObject();
        if (push) {
            cJSON_AddBoolToObject(push, "enable", true);
            cJSON_AddStringToObject(push, "host", IOT_MQTT_HOST);
            cJSON_AddNumberToObject(push, "port", IOT_MQTT_PORT);
            cJSON_AddBoolToObject(push, "connected", true);
            cJSON_AddNumberToObject(push, "tx_count", 1280);
            cJSON_AddItemToObject(resp, "push", push);
        }

        cJSON *cellular = cJSON_CreateObject();
        if (cellular) {
            cJSON_AddBoolToObject(cellular, "ready", true);
            cJSON_AddStringToObject(cellular, "imei", IOT_DEVICE_KEY);
            cJSON_AddNumberToObject(cellular, "csq", 24);
            cJSON_AddItemToObject(resp, "cellular", cellular);
        }

        cJSON_AddBoolToObject(resp, "persisted", true);
        cJSON_AddBoolToObject(resp, "pending_apply", false);
    } else if (strcmp(service_id, "ota_notify") == 0) {
        cJSON_AddBoolToObject(resp, "accepted", true);
        cJSON_AddStringToObject(resp, "current_version", "1.2.0");
    } else if (strcmp(service_id, "reboot") == 0) {
        cJSON *dly = params ? cJSON_GetObjectItemCaseSensitive(params, "delay_ms") : NULL;
        if (cJSON_IsNumber(dly) && dly->valueint >= 0) {
            reboot_delay_ms = dly->valueint;
        }
        cJSON_AddNumberToObject(resp, "reboot_in_ms", reboot_delay_ms);
        trigger_reboot = true;
    }

    char reply_topic[256];
    snprintf(reply_topic, sizeof(reply_topic), "sys/%s/%s/thing/service/%s/reply",
             IOT_PRODUCT_KEY, IOT_DEVICE_KEY, service_id);

    char *reply_str = cJSON_PrintUnformatted(resp);
    if (reply_str) {
        esp_mqtt_client_publish(app->client, reply_topic, reply_str, 0, 1, 0);
        ESP_LOGI(TAG, "[%s:%s] Published reply to %s: %s",
                 IOT_PRODUCT_KEY, IOT_DEVICE_KEY, reply_topic, reply_str);
        cJSON_free(reply_str);
    }

    cJSON_Delete(resp);
    cJSON_Delete(root);

    if (trigger_reboot) {
#if IOT_REBOOT_ENABLE
        ESP_LOGW(TAG, "Rebooting in %d ms...", reboot_delay_ms);
        vTaskDelay(pdMS_TO_TICKS(reboot_delay_ms));
        esp_restart();
#else
        ESP_LOGI(TAG, "Simulated reboot requested (delay_ms=%d, IOT_REBOOT_ENABLE=0)", reboot_delay_ms);
#endif
    }
}

static void reset_rx_assembly(sim_app_t *app) {
    if (app->rx_buf) {
        free(app->rx_buf);
        app->rx_buf = NULL;
    }
    app->rx_total_len = 0;
    app->rx_topic[0] = '\0';
}

static void mqtt_event_handler(void *handler_args, esp_event_base_t base, int32_t event_id, void *event_data) {
    (void)base;
    sim_app_t *app = (sim_app_t *)handler_args;
    esp_mqtt_event_handle_t event = (esp_mqtt_event_handle_t)event_data;

    switch ((esp_mqtt_event_id_t)event_id) {
    case MQTT_EVENT_CONNECTED:
        ESP_LOGI(TAG, "[%s:%s] Connected to VerneMQ (%s:%d)",
                 IOT_PRODUCT_KEY, IOT_DEVICE_KEY, IOT_MQTT_HOST, IOT_MQTT_PORT);
        xEventGroupSetBits(app->events, MQTT_CONNECTED_BIT);
        esp_mqtt_client_subscribe(app->client, app->service_invoke_sub, 1);
        publish_online_and_init_props(app);
        break;

    case MQTT_EVENT_DISCONNECTED:
        xEventGroupClearBits(app->events, MQTT_CONNECTED_BIT);
        reset_rx_assembly(app);
        ESP_LOGW(TAG, "[%s:%s] Disconnected from VerneMQ (auto-reconnect enabled)",
                 IOT_PRODUCT_KEY, IOT_DEVICE_KEY);
        break;

    case MQTT_EVENT_SUBSCRIBED:
        ESP_LOGI(TAG, "[%s:%s] Subscribed service invoke topic (msg_id=%d)",
                 IOT_PRODUCT_KEY, IOT_DEVICE_KEY, event->msg_id);
        break;

    case MQTT_EVENT_DATA: {
        if (event->current_data_offset < 0 || event->data_len < 0 || event->total_data_len < 0) {
            break;
        }
        size_t offset = (size_t)event->current_data_offset;
        size_t chunk_len = (size_t)event->data_len;
        size_t total_len = (size_t)event->total_data_len;

        if (offset == 0) {
            reset_rx_assembly(app);
            if (total_len > MAX_RX_PAYLOAD_LEN) {
                ESP_LOGW(TAG, "Dropped oversized MQTT payload: %u bytes", (unsigned)total_len);
                break;
            }
            if (event->topic && event->topic_len > 0) {
                size_t tlen = (size_t)event->topic_len;
                if (tlen >= sizeof(app->rx_topic)) {
                    tlen = sizeof(app->rx_topic) - 1U;
                }
                memcpy(app->rx_topic, event->topic, tlen);
                app->rx_topic[tlen] = '\0';
            }
            app->rx_buf = (char *)malloc(total_len + 1U);
            if (!app->rx_buf) {
                ESP_LOGE(TAG, "Out of memory allocating %u bytes for MQTT payload", (unsigned)(total_len + 1U));
                break;
            }
            app->rx_total_len = total_len;
        }

        if (!app->rx_buf || offset + chunk_len > app->rx_total_len) {
            reset_rx_assembly(app);
            break;
        }

        if (chunk_len > 0 && event->data) {
            memcpy(app->rx_buf + offset, event->data, chunk_len);
        }

        if (offset + chunk_len >= app->rx_total_len) {
            app->rx_buf[app->rx_total_len] = '\0';
            handle_service_invoke(app, app->rx_topic, app->rx_buf);
            reset_rx_assembly(app);
        }
        break;
    }

    case MQTT_EVENT_ERROR:
        if (event->error_handle) {
            ESP_LOGE(TAG, "MQTT_EVENT_ERROR type=%d connect_rc=%d sock_errno=%d",
                     (int)event->error_handle->error_type,
                     (int)event->error_handle->connect_return_code,
                     event->error_handle->esp_transport_sock_errno);
        } else {
            ESP_LOGE(TAG, "MQTT_EVENT_ERROR");
        }
        break;

    default:
        break;
    }
}

static void sleep_ms_interruptible(sim_app_t *app, int total_ms) {
    int remaining = total_ms;
    while (remaining > 0 && !app->stop_requested) {
        int chunk = remaining > 200 ? 200 : remaining;
        vTaskDelay(pdMS_TO_TICKS(chunk));
        remaining -= chunk;
    }
}

static void report_task_fn(void *arg) {
    sim_app_t *app = (sim_app_t *)arg;

    char *rid_buf = (char *)malloc(2048);
    char *gps_buf = (char *)malloc(512);
    if (!rid_buf || !gps_buf) {
        ESP_LOGE(TAG, "Failed to allocate report buffers");
        free(rid_buf);
        free(gps_buf);
        app->report_task = NULL;
        vTaskDelete(NULL);
        return;
    }

    long step = 0;
    while (!app->stop_requested && (IOT_REPORT_COUNT == 0 || step < IOT_REPORT_COUNT)) {
        EventBits_t bits = xEventGroupWaitBits(
            app->events, MQTT_CONNECTED_BIT, pdFALSE, pdTRUE, pdMS_TO_TICKS(500));
        if ((bits & MQTT_CONNECTED_BIT) == 0) {
            continue;
        }

        int64_t now_ms = realtime_ms();
        int64_t cap_ms = monotonic_ms() - app->boot_ms;
        int angle = (int)((step * 10) % 360);
        double rad = (double)angle * M_PI / 180.0;
        double drone_lat = 22.7364902 + 0.001 * sin(rad);
        double drone_lon = 113.8765335 + 0.001 * cos(rad);

        int rn = snprintf(
            rid_buf, 2048,
            "{\"level\":\"INFO\",\"params\":{\"detector_sn\":\"%s\",\"standard\":\"GB 46750-2025\","
            "\"source_type\":\"wifi\",\"channel\":6,\"channel_desc\":\"2.4GHz\","
            "\"capture_time_ms\":%" PRId64 ",\"source_mac\":\"8C:1E:D9:3B:AE:1D\",\"rssi_dbm\":-71,"
            "\"protocol_version\":\"V1.0\",\"serial_number\":\"1581F8HGX261H00A1CJ1\","
            "\"drone_model\":\"Matrice 4TD\",\"real_name_registration\":null,"
            "\"operation_category\":\"开放类\",\"drone_class\":\"轻型\","
            "\"gcs\":{\"type\":\"地面控制站\",\"longitude\":113.8762366,\"latitude\":22.7441417,\"altitude\":49.5},"
            "\"drone\":{\"longitude\":%.7f,\"latitude\":%.7f,\"track_angle\":%.1f,"
            "\"ground_speed\":10.9,\"relative_altitude\":118.0,\"vertical_speed\":0.0,"
            "\"altitude\":168.0,\"barometric_altitude\":124.0},"
            "\"status\":{\"operation_status\":\"空中\",\"coordinate_system\":\"WGS-84\","
            "\"horizontal_accuracy\":12,\"vertical_accuracy\":2,\"speed_accuracy\":4},"
            "\"timestamp_ms\":%" PRId64 ",\"timestamp_accuracy\":1}}",
            IOT_DEVICE_KEY, cap_ms, drone_lon, drone_lat, (double)angle, now_ms);
        if (rn > 0 && rn < 2048) {
            esp_mqtt_client_publish(app->client, app->rid_event_topic, rid_buf, rn, 0, 0);
        }

        if (step % 5 == 0) {
            int gn = snprintf(
                gps_buf, 512,
                "{\"params\":{\"gps\":{\"detector_sn\":\"%s\",\"lat\":22.7499338,\"lon\":113.8866923,"
                "\"alt_m\":86.0,\"geoid_m\":-3.1,\"speed_kmh\":0.249,\"course_deg\":120.0,"
                "\"fixq\":1,\"sats\":12,\"hdop\":0.95,\"gps_utc_time_ms\":%" PRId64 "}}}",
                IOT_DEVICE_KEY, now_ms);
            if (gn > 0 && gn < 512) {
                esp_mqtt_client_publish(app->client, app->prop_post_topic, gps_buf, gn, 1, 0);
            }
            ESP_LOGI(TAG, "[%s:%s] Published rid_detected event & gps property (step=%ld)",
                     IOT_PRODUCT_KEY, IOT_DEVICE_KEY, step);
        } else {
            ESP_LOGI(TAG, "[%s:%s] Published rid_detected event (step=%ld)",
                     IOT_PRODUCT_KEY, IOT_DEVICE_KEY, step);
        }

        step++;
        if (IOT_REPORT_COUNT == 0 || step < IOT_REPORT_COUNT) {
            sleep_ms_interruptible(app, IOT_REPORT_INTERVAL_MS);
        }
    }

    free(rid_buf);
    free(gps_buf);
    app->report_task = NULL;
    vTaskDelete(NULL);
}

esp_err_t device_simulator_start(void) {
    if (s_app.client != NULL) {
        return ESP_ERR_INVALID_STATE;
    }

    memset(&s_app, 0, sizeof(s_app));
    s_app.gps_interval_ms = 60000;
    s_app.boot_ms = monotonic_ms();

    snprintf(s_app.broker_uri, sizeof(s_app.broker_uri), "mqtt://%s:%d", IOT_MQTT_HOST, IOT_MQTT_PORT);
    snprintf(s_app.client_id, sizeof(s_app.client_id), "%s:%s", IOT_PRODUCT_KEY, IOT_DEVICE_KEY);
    snprintf(s_app.username, sizeof(s_app.username), "%s&%s", IOT_PRODUCT_KEY, IOT_DEVICE_KEY);

    snprintf(s_app.status_topic, sizeof(s_app.status_topic),
             "sys/%s/%s/thing/status", IOT_PRODUCT_KEY, IOT_DEVICE_KEY);
    snprintf(s_app.prop_post_topic, sizeof(s_app.prop_post_topic),
             "sys/%s/%s/thing/property/post", IOT_PRODUCT_KEY, IOT_DEVICE_KEY);
    snprintf(s_app.rid_event_topic, sizeof(s_app.rid_event_topic),
             "sys/%s/%s/thing/event/rid_detected/post", IOT_PRODUCT_KEY, IOT_DEVICE_KEY);
    snprintf(s_app.fault_event_topic, sizeof(s_app.fault_event_topic),
             "sys/%s/%s/thing/event/device_fault/post", IOT_PRODUCT_KEY, IOT_DEVICE_KEY);
    snprintf(s_app.service_invoke_sub, sizeof(s_app.service_invoke_sub),
             "sys/%s/%s/thing/service/+/invoke", IOT_PRODUCT_KEY, IOT_DEVICE_KEY);

    s_app.events = xEventGroupCreate();
    s_app.state_lock = xSemaphoreCreateMutex();
    if (!s_app.events || !s_app.state_lock) {
        if (s_app.events) vEventGroupDelete(s_app.events);
        if (s_app.state_lock) vSemaphoreDelete(s_app.state_lock);
        memset(&s_app, 0, sizeof(s_app));
        return ESP_ERR_NO_MEM;
    }

#if ESP_IDF_VERSION >= ESP_IDF_VERSION_VAL(5, 0, 0)
    esp_mqtt_client_config_t mqtt_cfg = {
        .broker = {
            .address = {
                .uri = s_app.broker_uri,
            },
        },
        .credentials = {
            .client_id = s_app.client_id,
            .username = s_app.username,
            .authentication = {
                .password = IOT_DEVICE_SECRET,
            },
        },
        .session = {
            .keepalive = 60,
            .disable_clean_session = false,
            .protocol_ver = MQTT_PROTOCOL_V_3_1_1,
            .last_will = {
                .topic = s_app.status_topic,
                .msg = WILL_PAYLOAD,
                .msg_len = (int)strlen(WILL_PAYLOAD),
                .qos = 1,
                .retain = 0,
            },
        },
        .buffer = {
            .size = 2048,
            .out_size = 4096,
        },
    };
#else
    esp_mqtt_client_config_t mqtt_cfg = {
        .uri = s_app.broker_uri,
        .client_id = s_app.client_id,
        .username = s_app.username,
        .password = IOT_DEVICE_SECRET,
        .keepalive = 60,
        .disable_clean_session = false,
        .protocol_ver = MQTT_PROTOCOL_V_3_1_1,
        .lwt_topic = s_app.status_topic,
        .lwt_msg = WILL_PAYLOAD,
        .lwt_msg_len = (int)strlen(WILL_PAYLOAD),
        .lwt_qos = 1,
        .lwt_retain = 0,
        .buffer_size = 2048,
        .out_buffer_size = 4096,
    };
#endif

    s_app.client = esp_mqtt_client_init(&mqtt_cfg);
    if (!s_app.client) {
        vEventGroupDelete(s_app.events);
        vSemaphoreDelete(s_app.state_lock);
        memset(&s_app, 0, sizeof(s_app));
        return ESP_FAIL;
    }

    esp_err_t err = esp_mqtt_client_register_event(s_app.client, MQTT_EVENT_ANY, mqtt_event_handler, &s_app);
    if (err != ESP_OK) {
        esp_mqtt_client_destroy(s_app.client);
        vEventGroupDelete(s_app.events);
        vSemaphoreDelete(s_app.state_lock);
        memset(&s_app, 0, sizeof(s_app));
        return err;
    }

    err = esp_mqtt_client_start(s_app.client);
    if (err != ESP_OK) {
        esp_mqtt_client_destroy(s_app.client);
        vEventGroupDelete(s_app.events);
        vSemaphoreDelete(s_app.state_lock);
        memset(&s_app, 0, sizeof(s_app));
        return err;
    }

    BaseType_t ok = xTaskCreate(
        report_task_fn, "iot_dev_sim", IOT_SIM_TASK_STACK_SIZE, &s_app, IOT_SIM_TASK_PRIO, &s_app.report_task);
    if (ok != pdPASS) {
        esp_mqtt_client_stop(s_app.client);
        esp_mqtt_client_destroy(s_app.client);
        vEventGroupDelete(s_app.events);
        vSemaphoreDelete(s_app.state_lock);
        memset(&s_app, 0, sizeof(s_app));
        return ESP_ERR_NO_MEM;
    }

    return ESP_OK;
}

void device_simulator_stop(void) {
    if (s_app.client == NULL) {
        return;
    }

    s_app.stop_requested = true;
    for (int i = 0; i < 20 && s_app.report_task != NULL; i++) {
        vTaskDelay(pdMS_TO_TICKS(50));
    }

    esp_mqtt_client_stop(s_app.client);
    esp_mqtt_client_destroy(s_app.client);
    reset_rx_assembly(&s_app);

    if (s_app.events) {
        vEventGroupDelete(s_app.events);
    }
    if (s_app.state_lock) {
        vSemaphoreDelete(s_app.state_lock);
    }
    memset(&s_app, 0, sizeof(s_app));
}
