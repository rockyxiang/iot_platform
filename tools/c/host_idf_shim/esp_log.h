#pragma once

void host_esp_log(const char *level, const char *tag, const char *fmt, ...);

#define ESP_LOGI(tag, ...) host_esp_log("I", tag, __VA_ARGS__)
#define ESP_LOGW(tag, ...) host_esp_log("W", tag, __VA_ARGS__)
#define ESP_LOGE(tag, ...) host_esp_log("E", tag, __VA_ARGS__)
