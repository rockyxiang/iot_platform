#define _POSIX_C_SOURCE 200809L

#include <arpa/inet.h>
#include <ctype.h>
#include <errno.h>
#include <math.h>
#include <netdb.h>
#include <pthread.h>
#include <stdarg.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/time.h>
#include <time.h>
#include <unistd.h>

#include "cJSON.h"
#include "esp_err.h"
#include "esp_idf_version.h"
#include "esp_log.h"
#include "esp_system.h"
#include "esp_timer.h"
#include "freertos/FreeRTOS.h"
#include "freertos/event_groups.h"
#include "freertos/semphr.h"
#include "freertos/task.h"
#include "mqtt_client.h"

/* ================= Utilities ================= */

static char *shim_strdup(const char *s) {
    if (!s) {
        return NULL;
    }
    size_t len = strlen(s);
    char *p = (char *)malloc(len + 1);
    if (p) {
        memcpy(p, s, len + 1);
    }
    return p;
}

int64_t esp_timer_get_time(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (int64_t)ts.tv_sec * 1000000LL + (int64_t)(ts.tv_nsec / 1000LL);
}

void esp_restart(void) {
    exit(0);
}

static pthread_mutex_t g_log_lock = PTHREAD_MUTEX_INITIALIZER;

void host_esp_log(const char *level, const char *tag, const char *fmt, ...) {
    int64_t ms = esp_timer_get_time() / 1000LL;
    va_list ap;
    pthread_mutex_lock(&g_log_lock);
    printf("%s (%lld) %s: ", level, (long long)ms, tag ? tag : "");
    va_start(ap, fmt);
    vprintf(fmt, ap);
    va_end(ap);
    putchar('\n');
    fflush(stdout);
    pthread_mutex_unlock(&g_log_lock);
}

/* ================= FreeRTOS Shim ================= */

SemaphoreHandle_t xSemaphoreCreateMutex(void) {
    pthread_mutex_t *m = (pthread_mutex_t *)malloc(sizeof(pthread_mutex_t));
    if (!m) {
        return NULL;
    }
    if (pthread_mutex_init(m, NULL) != 0) {
        free(m);
        return NULL;
    }
    return (SemaphoreHandle_t)m;
}

BaseType_t xSemaphoreTake(SemaphoreHandle_t sem, TickType_t ticks) {
    (void)ticks;
    if (!sem) {
        return pdFALSE;
    }
    return pthread_mutex_lock((pthread_mutex_t *)sem) == 0 ? pdTRUE : pdFALSE;
}

BaseType_t xSemaphoreGive(SemaphoreHandle_t sem) {
    if (!sem) {
        return pdFALSE;
    }
    return pthread_mutex_unlock((pthread_mutex_t *)sem) == 0 ? pdTRUE : pdFALSE;
}

void vSemaphoreDelete(SemaphoreHandle_t sem) {
    if (!sem) {
        return;
    }
    pthread_mutex_destroy((pthread_mutex_t *)sem);
    free(sem);
}

typedef struct {
    pthread_mutex_t lock;
    pthread_cond_t cond;
    EventBits_t bits;
} host_event_group_t;

EventGroupHandle_t xEventGroupCreate(void) {
    host_event_group_t *eg = (host_event_group_t *)calloc(1, sizeof(host_event_group_t));
    if (!eg) {
        return NULL;
    }
    pthread_mutex_init(&eg->lock, NULL);
    pthread_cond_init(&eg->cond, NULL);
    return (EventGroupHandle_t)eg;
}

EventBits_t xEventGroupSetBits(EventGroupHandle_t eg_h, EventBits_t bits) {
    host_event_group_t *eg = (host_event_group_t *)eg_h;
    if (!eg) {
        return 0;
    }
    pthread_mutex_lock(&eg->lock);
    eg->bits |= bits;
    EventBits_t cur = eg->bits;
    pthread_cond_broadcast(&eg->cond);
    pthread_mutex_unlock(&eg->lock);
    return cur;
}

EventBits_t xEventGroupClearBits(EventGroupHandle_t eg_h, EventBits_t bits) {
    host_event_group_t *eg = (host_event_group_t *)eg_h;
    if (!eg) {
        return 0;
    }
    pthread_mutex_lock(&eg->lock);
    EventBits_t prev = eg->bits;
    eg->bits &= ~bits;
    pthread_mutex_unlock(&eg->lock);
    return prev;
}

static int bits_match(EventBits_t cur, EventBits_t target, BaseType_t wait_all) {
    if (wait_all) {
        return (cur & target) == target;
    }
    return (cur & target) != 0;
}

EventBits_t xEventGroupWaitBits(
    EventGroupHandle_t eg_h,
    EventBits_t bits,
    BaseType_t clear_on_exit,
    BaseType_t wait_all,
    TickType_t ticks
) {
    host_event_group_t *eg = (host_event_group_t *)eg_h;
    if (!eg) {
        return 0;
    }
    struct timespec deadline;
    if (ticks != portMAX_DELAY) {
        clock_gettime(CLOCK_REALTIME, &deadline);
        long add_ns = (long)(ticks % 1000U) * 1000000L;
        deadline.tv_sec += (time_t)(ticks / 1000U);
        deadline.tv_nsec += add_ns;
        if (deadline.tv_nsec >= 1000000000L) {
            deadline.tv_sec += 1;
            deadline.tv_nsec -= 1000000000L;
        }
    }

    pthread_mutex_lock(&eg->lock);
    while (!bits_match(eg->bits, bits, wait_all)) {
        if (ticks == 0) {
            break;
        }
        if (ticks == portMAX_DELAY) {
            pthread_cond_wait(&eg->cond, &eg->lock);
        } else {
            int rc = pthread_cond_timedwait(&eg->cond, &eg->lock, &deadline);
            if (rc == ETIMEDOUT) {
                break;
            }
        }
    }
    EventBits_t cur = eg->bits;
    if (clear_on_exit && bits_match(cur, bits, wait_all)) {
        eg->bits &= ~bits;
    }
    pthread_mutex_unlock(&eg->lock);
    return cur;
}

void vEventGroupDelete(EventGroupHandle_t eg_h) {
    host_event_group_t *eg = (host_event_group_t *)eg_h;
    if (!eg) {
        return;
    }
    pthread_cond_destroy(&eg->cond);
    pthread_mutex_destroy(&eg->lock);
    free(eg);
}

typedef struct {
    TaskFunction_t fn;
    void *arg;
} task_trampoline_t;

static void *task_trampoline(void *arg) {
    task_trampoline_t *t = (task_trampoline_t *)arg;
    TaskFunction_t fn = t->fn;
    void *user_arg = t->arg;
    free(t);
    fn(user_arg);
    return NULL;
}

BaseType_t xTaskCreate(
    TaskFunction_t fn,
    const char *name,
    uint32_t stack,
    void *arg,
    UBaseType_t prio,
    TaskHandle_t *handle
) {
    (void)name;
    (void)stack;
    (void)prio;
    task_trampoline_t *t = (task_trampoline_t *)malloc(sizeof(task_trampoline_t));
    if (!t) {
        return pdFALSE;
    }
    t->fn = fn;
    t->arg = arg;

    pthread_t tid;
    pthread_attr_t attr;
    pthread_attr_init(&attr);
    pthread_attr_setdetachstate(&attr, PTHREAD_CREATE_DETACHED);
    int rc = pthread_create(&tid, &attr, task_trampoline, t);
    pthread_attr_destroy(&attr);
    if (rc != 0) {
        free(t);
        return pdFALSE;
    }
    if (handle) {
        *handle = (TaskHandle_t)(uintptr_t)tid;
    }
    return pdPASS;
}

void vTaskDelay(TickType_t ticks) {
    struct timespec req;
    req.tv_sec = (time_t)(ticks / 1000U);
    req.tv_nsec = (long)(ticks % 1000U) * 1000000L;
    while (nanosleep(&req, &req) == -1 && errno == EINTR) {
    }
}

void vTaskDelete(TaskHandle_t task) {
    (void)task;
}

/* ================= Lightweight cJSON Shim ================= */

enum {
    CJSON_INVALID = 0,
    CJSON_FALSE = 1,
    CJSON_TRUE = 2,
    CJSON_NULL = 4,
    CJSON_NUMBER = 8,
    CJSON_STRING = 16,
    CJSON_ARRAY = 32,
    CJSON_OBJECT = 64
};

static cJSON *cjson_new_item(int type) {
    cJSON *item = (cJSON *)calloc(1, sizeof(cJSON));
    if (item) {
        item->type = type;
    }
    return item;
}

cJSON *cJSON_CreateObject(void) {
    return cjson_new_item(CJSON_OBJECT);
}

void cJSON_Delete(cJSON *item) {
    while (item) {
        cJSON *next = item->next;
        if (item->child) {
            cJSON_Delete(item->child);
        }
        free(item->valuestring);
        free(item->string);
        free(item);
        item = next;
    }
}

void cJSON_free(void *object) {
    free(object);
}

cJSON_bool cJSON_IsString(const cJSON *item) {
    return item && item->type == CJSON_STRING;
}

cJSON_bool cJSON_IsNumber(const cJSON *item) {
    return item && item->type == CJSON_NUMBER;
}

cJSON_bool cJSON_IsObject(const cJSON *item) {
    return item && item->type == CJSON_OBJECT;
}

cJSON *cJSON_GetObjectItemCaseSensitive(const cJSON *object, const char *string) {
    if (!cJSON_IsObject(object) || !string) {
        return NULL;
    }
    for (cJSON *c = object->child; c != NULL; c = c->next) {
        if (c->string && strcmp(c->string, string) == 0) {
            return c;
        }
    }
    return NULL;
}

cJSON_bool cJSON_AddItemToObject(cJSON *object, const char *string, cJSON *item) {
    if (!cJSON_IsObject(object) || !string || !item) {
        return 0;
    }
    free(item->string);
    item->string = shim_strdup(string);
    if (!item->string) {
        return 0;
    }
    item->next = NULL;
    item->prev = NULL;
    if (!object->child) {
        object->child = item;
    } else {
        cJSON *tail = object->child;
        while (tail->next) {
            tail = tail->next;
        }
        tail->next = item;
        item->prev = tail;
    }
    return 1;
}

cJSON *cJSON_AddStringToObject(cJSON *object, const char *name, const char *string) {
    cJSON *item = cjson_new_item(CJSON_STRING);
    if (!item) {
        return NULL;
    }
    item->valuestring = shim_strdup(string ? string : "");
    if (!item->valuestring || !cJSON_AddItemToObject(object, name, item)) {
        cJSON_Delete(item);
        return NULL;
    }
    return item;
}

cJSON *cJSON_AddNumberToObject(cJSON *object, const char *name, double number) {
    cJSON *item = cjson_new_item(CJSON_NUMBER);
    if (!item) {
        return NULL;
    }
    item->valuedouble = number;
    item->valueint = (int)number;
    if (!cJSON_AddItemToObject(object, name, item)) {
        cJSON_Delete(item);
        return NULL;
    }
    return item;
}

cJSON *cJSON_AddBoolToObject(cJSON *object, const char *name, cJSON_bool boolean) {
    cJSON *item = cjson_new_item(boolean ? CJSON_TRUE : CJSON_FALSE);
    if (!item) {
        return NULL;
    }
    item->valueint = boolean ? 1 : 0;
    if (!cJSON_AddItemToObject(object, name, item)) {
        cJSON_Delete(item);
        return NULL;
    }
    return item;
}

static const char *skip_ws(const char *p) {
    while (*p && (unsigned char)*p <= 0x20) {
        p++;
    }
    return p;
}

static const char *parse_string_raw(const char *p, char **out) {
    if (*p != '"') {
        return NULL;
    }
    p++;
    const char *scan = p;
    size_t max_len = 0;
    while (*scan && *scan != '"') {
        if (*scan == '\\' && scan[1] != '\0') {
            scan += 2;
            max_len += 4;
        } else {
            scan++;
            max_len++;
        }
    }
    if (*scan != '"') {
        return NULL;
    }
    char *buf = (char *)malloc(max_len + 1);
    if (!buf) {
        return NULL;
    }
    size_t j = 0;
    while (*p != '"') {
        if (*p == '\\') {
            p++;
            char c = *p++;
            if (c == 'n') buf[j++] = '\n';
            else if (c == 'r') buf[j++] = '\r';
            else if (c == 't') buf[j++] = '\t';
            else if (c == 'b') buf[j++] = '\b';
            else if (c == 'f') buf[j++] = '\f';
            else buf[j++] = c;
        } else {
            buf[j++] = *p++;
        }
    }
    buf[j] = '\0';
    *out = buf;
    return p + 1;
}

static const char *parse_value(const char *p, cJSON **out);

static const char *parse_array(const char *p, cJSON **out) {
    p = skip_ws(p + 1);
    cJSON *arr = cjson_new_item(CJSON_ARRAY);
    if (!arr) {
        return NULL;
    }
    if (*p == ']') {
        *out = arr;
        return p + 1;
    }
    cJSON *tail = NULL;
    while (*p) {
        cJSON *child = NULL;
        p = parse_value(skip_ws(p), &child);
        if (!p) {
            cJSON_Delete(arr);
            return NULL;
        }
        if (!arr->child) {
            arr->child = child;
        } else {
            tail->next = child;
            child->prev = tail;
        }
        tail = child;
        p = skip_ws(p);
        if (*p == ',') {
            p++;
        } else if (*p == ']') {
            *out = arr;
            return p + 1;
        } else {
            cJSON_Delete(arr);
            return NULL;
        }
    }
    cJSON_Delete(arr);
    return NULL;
}

static const char *parse_object(const char *p, cJSON **out) {
    p = skip_ws(p + 1);
    cJSON *obj = cjson_new_item(CJSON_OBJECT);
    if (!obj) {
        return NULL;
    }
    if (*p == '}') {
        *out = obj;
        return p + 1;
    }
    cJSON *tail = NULL;
    while (*p) {
        char *key = NULL;
        p = skip_ws(p);
        p = parse_string_raw(p, &key);
        if (!p) {
            cJSON_Delete(obj);
            return NULL;
        }
        p = skip_ws(p);
        if (*p != ':') {
            free(key);
            cJSON_Delete(obj);
            return NULL;
        }
        cJSON *val = NULL;
        p = parse_value(skip_ws(p + 1), &val);
        if (!p) {
            free(key);
            cJSON_Delete(obj);
            return NULL;
        }
        val->string = key;
        if (!obj->child) {
            obj->child = val;
        } else {
            tail->next = val;
            val->prev = tail;
        }
        tail = val;
        p = skip_ws(p);
        if (*p == ',') {
            p++;
        } else if (*p == '}') {
            *out = obj;
            return p + 1;
        } else {
            cJSON_Delete(obj);
            return NULL;
        }
    }
    cJSON_Delete(obj);
    return NULL;
}

static const char *parse_value(const char *p, cJSON **out) {
    p = skip_ws(p);
    if (*p == '"') {
        char *s = NULL;
        const char *next = parse_string_raw(p, &s);
        if (!next) {
            return NULL;
        }
        cJSON *item = cjson_new_item(CJSON_STRING);
        if (!item) {
            free(s);
            return NULL;
        }
        item->valuestring = s;
        *out = item;
        return next;
    }
    if (*p == '{') {
        return parse_object(p, out);
    }
    if (*p == '[') {
        return parse_array(p, out);
    }
    if (strncmp(p, "true", 4) == 0) {
        cJSON *item = cjson_new_item(CJSON_TRUE);
        if (!item) return NULL;
        item->valueint = 1;
        *out = item;
        return p + 4;
    }
    if (strncmp(p, "false", 5) == 0) {
        cJSON *item = cjson_new_item(CJSON_FALSE);
        if (!item) return NULL;
        *out = item;
        return p + 5;
    }
    if (strncmp(p, "null", 4) == 0) {
        cJSON *item = cjson_new_item(CJSON_NULL);
        if (!item) return NULL;
        *out = item;
        return p + 4;
    }
    if (*p == '-' || isdigit((unsigned char)*p)) {
        char *endptr = NULL;
        double val = strtod(p, &endptr);
        if (endptr == p) {
            return NULL;
        }
        cJSON *item = cjson_new_item(CJSON_NUMBER);
        if (!item) return NULL;
        item->valuedouble = val;
        item->valueint = (int)val;
        *out = item;
        return endptr;
    }
    return NULL;
}

cJSON *cJSON_Parse(const char *value) {
    if (!value) {
        return NULL;
    }
    cJSON *root = NULL;
    const char *end = parse_value(value, &root);
    if (!end) {
        return NULL;
    }
    end = skip_ws(end);
    if (*end != '\0') {
        cJSON_Delete(root);
        return NULL;
    }
    return root;
}

typedef struct {
    char *buf;
    size_t len;
    size_t cap;
} strbuf_t;

static int sb_ensure(strbuf_t *sb, size_t extra) {
    if (sb->len + extra + 1 <= sb->cap) {
        return 0;
    }
    size_t new_cap = sb->cap ? sb->cap * 2 : 256;
    while (new_cap < sb->len + extra + 1) {
        new_cap *= 2;
    }
    char *nb = (char *)realloc(sb->buf, new_cap);
    if (!nb) {
        return -1;
    }
    sb->buf = nb;
    sb->cap = new_cap;
    return 0;
}

static int sb_append_n(strbuf_t *sb, const char *s, size_t n) {
    if (sb_ensure(sb, n) != 0) {
        return -1;
    }
    memcpy(sb->buf + sb->len, s, n);
    sb->len += n;
    sb->buf[sb->len] = '\0';
    return 0;
}

static int sb_append(strbuf_t *sb, const char *s) {
    return sb_append_n(sb, s, strlen(s));
}

static int sb_append_json_str(strbuf_t *sb, const char *s) {
    if (sb_append_n(sb, "\"", 1) != 0) return -1;
    for (size_t i = 0; s[i] != '\0'; i++) {
        unsigned char c = (unsigned char)s[i];
        if (c == '"' || c == '\\') {
            char esc[2] = {'\\', (char)c};
            if (sb_append_n(sb, esc, 2) != 0) return -1;
        } else if (c == '\n') {
            if (sb_append_n(sb, "\\n", 2) != 0) return -1;
        } else if (c == '\r') {
            if (sb_append_n(sb, "\\r", 2) != 0) return -1;
        } else if (c == '\t') {
            if (sb_append_n(sb, "\\t", 2) != 0) return -1;
        } else if (c < 0x20) {
            char u[8];
            snprintf(u, sizeof(u), "\\u%04x", c);
            if (sb_append(sb, u) != 0) return -1;
        } else {
            char ch = (char)c;
            if (sb_append_n(sb, &ch, 1) != 0) return -1;
        }
    }
    return sb_append_n(sb, "\"", 1);
}

static int print_value(strbuf_t *sb, const cJSON *item) {
    if (!item) {
        return sb_append(sb, "null");
    }
    switch (item->type) {
    case CJSON_FALSE:
        return sb_append(sb, "false");
    case CJSON_TRUE:
        return sb_append(sb, "true");
    case CJSON_NULL:
        return sb_append(sb, "null");
    case CJSON_NUMBER: {
        char num[64];
        double v = item->valuedouble;
        if (fabs(v) < 9e15 && v == (double)(long long)v) {
            snprintf(num, sizeof(num), "%lld", (long long)v);
        } else {
            snprintf(num, sizeof(num), "%.15g", v);
        }
        return sb_append(sb, num);
    }
    case CJSON_STRING:
        return sb_append_json_str(sb, item->valuestring ? item->valuestring : "");
    case CJSON_ARRAY: {
        if (sb_append_n(sb, "[", 1) != 0) return -1;
        for (cJSON *c = item->child; c != NULL; c = c->next) {
            if (print_value(sb, c) != 0) return -1;
            if (c->next && sb_append_n(sb, ",", 1) != 0) return -1;
        }
        return sb_append_n(sb, "]", 1);
    }
    case CJSON_OBJECT: {
        if (sb_append_n(sb, "{", 1) != 0) return -1;
        for (cJSON *c = item->child; c != NULL; c = c->next) {
            if (sb_append_json_str(sb, c->string ? c->string : "") != 0) return -1;
            if (sb_append_n(sb, ":", 1) != 0) return -1;
            if (print_value(sb, c) != 0) return -1;
            if (c->next && sb_append_n(sb, ",", 1) != 0) return -1;
        }
        return sb_append_n(sb, "}", 1);
    }
    default:
        return -1;
    }
}

char *cJSON_PrintUnformatted(const cJSON *item) {
    strbuf_t sb = {NULL, 0, 0};
    if (print_value(&sb, item) != 0) {
        free(sb.buf);
        return NULL;
    }
    return sb.buf;
}

/* ================= esp_mqtt Client Shim ================= */

struct esp_mqtt_client {
    char *host;
    int port;
    char *client_id;
    char *username;
    char *password;
    char *will_topic;
    char *will_msg;
    int will_msg_len;
    int will_qos;
    int will_retain;
    bool disable_clean_session;
    uint16_t keepalive;

    esp_event_handler_t handler;
    void *handler_arg;

    int sock;
    int connected;
    volatile sig_atomic_t stop_requested;
    uint16_t next_pkt_id;
    pthread_mutex_t write_lock;
    pthread_t worker;
    int worker_started;
};

static int parse_mqtt_uri(const char *uri, char **host_out, int *port_out) {
    if (!uri) {
        return -1;
    }
    const char *p = uri;
    const char *scheme = strstr(uri, "://");
    if (scheme) {
        p = scheme + 3;
    }
    const char *slash = strchr(p, '/');
    size_t hostport_len = slash ? (size_t)(slash - p) : strlen(p);
    if (hostport_len == 0) {
        return -1;
    }

    char *hp = (char *)malloc(hostport_len + 1);
    if (!hp) {
        return -1;
    }
    memcpy(hp, p, hostport_len);
    hp[hostport_len] = '\0';

    int port = 1883;
    char *colon = strrchr(hp, ':');
    if (colon) {
        *colon = '\0';
        port = atoi(colon + 1);
        if (port <= 0) {
            port = 1883;
        }
    }
    *host_out = hp;
    *port_out = port;
    return 0;
}

static int send_all(int fd, const void *buf, size_t len) {
    const uint8_t *p = (const uint8_t *)buf;
    size_t sent = 0;
    while (sent < len) {
        ssize_t n = send(fd, p + sent, len - sent, 0);
        if (n < 0) {
            if (errno == EINTR) {
                continue;
            }
            return -1;
        }
        if (n == 0) {
            return -1;
        }
        sent += (size_t)n;
    }
    return 0;
}

static int recv_exact(struct esp_mqtt_client *c, int fd, uint8_t *buf, size_t n, int allow_first_timeout) {
    size_t got = 0;
    while (got < n) {
        if (c->stop_requested) {
            return -1;
        }
        ssize_t r = recv(fd, buf + got, n - got, 0);
        if (r < 0) {
            if (errno == EINTR) {
                continue;
            }
            if ((errno == EAGAIN || errno == EWOULDBLOCK) && allow_first_timeout && got == 0) {
                return 1;
            }
            if (errno == EAGAIN || errno == EWOULDBLOCK) {
                continue;
            }
            return -1;
        }
        if (r == 0) {
            return -1;
        }
        got += (size_t)r;
    }
    return 0;
}

static size_t encode_rem_len(size_t len, uint8_t out[4]) {
    size_t idx = 0;
    do {
        uint8_t d = (uint8_t)(len % 128U);
        len /= 128U;
        if (len > 0) {
            d |= 0x80U;
        }
        out[idx++] = d;
    } while (len > 0 && idx < 4);
    return idx;
}

static size_t write_mqtt_bytes(uint8_t *dst, const char *s, size_t slen) {
    dst[0] = (uint8_t)((slen >> 8) & 0xFFU);
    dst[1] = (uint8_t)(slen & 0xFFU);
    if (slen > 0) {
        memcpy(dst + 2, s, slen);
    }
    return 2 + slen;
}

static size_t write_mqtt_str(uint8_t *dst, const char *s) {
    return write_mqtt_bytes(dst, s, s ? strlen(s) : 0);
}

static uint16_t alloc_pkt_id(struct esp_mqtt_client *c) {
    pthread_mutex_lock(&c->write_lock);
    uint16_t pid = c->next_pkt_id;
    c->next_pkt_id = (uint16_t)((c->next_pkt_id % 65535U) + 1U);
    pthread_mutex_unlock(&c->write_lock);
    return pid;
}

static int read_mqtt_packet(
    struct esp_mqtt_client *c,
    int fd,
    uint8_t *out_first,
    uint8_t **out_body,
    size_t *out_len,
    int allow_timeout
) {
    uint8_t first = 0;
    int rc = recv_exact(c, fd, &first, 1, allow_timeout);
    if (rc != 0) {
        return rc;
    }
    size_t mult = 1;
    size_t rem = 0;
    for (int i = 0; i < 4; i++) {
        uint8_t b = 0;
        if (recv_exact(c, fd, &b, 1, 0) != 0) {
            return -1;
        }
        rem += (size_t)(b & 0x7FU) * mult;
        if ((b & 0x80U) == 0) {
            break;
        }
        mult *= 128U;
        if (i == 3) {
            return -1;
        }
    }
    uint8_t *body = NULL;
    if (rem > 0) {
        body = (uint8_t *)malloc(rem);
        if (!body) {
            return -1;
        }
        if (recv_exact(c, fd, body, rem, 0) != 0) {
            free(body);
            return -1;
        }
    }
    *out_first = first;
    *out_body = body;
    *out_len = rem;
    return 0;
}

static void dispatch_event(struct esp_mqtt_client *c, esp_mqtt_event_id_t id, esp_mqtt_event_t *ev) {
    if (!c->handler) {
        return;
    }
    ev->event_id = id;
    ev->client = c;
    c->handler(c->handler_arg, "MQTT_EVENTS", (int32_t)id, ev);
}

static int tcp_connect_host(const char *host, int port, int *err_out) {
    char port_str[16];
    snprintf(port_str, sizeof(port_str), "%d", port);

    struct addrinfo hints;
    memset(&hints, 0, sizeof(hints));
    hints.ai_family = AF_UNSPEC;
    hints.ai_socktype = SOCK_STREAM;

    struct addrinfo *res = NULL;
    int gai = getaddrinfo(host, port_str, &hints, &res);
    if (gai != 0) {
        *err_out = EHOSTUNREACH;
        return -1;
    }

    int sock = -1;
    int last_err = 0;
    for (struct addrinfo *rp = res; rp != NULL; rp = rp->ai_next) {
        sock = socket(rp->ai_family, rp->ai_socktype, rp->ai_protocol);
        if (sock < 0) {
            last_err = errno;
            continue;
        }
        struct timeval tv;
        tv.tv_sec = 5;
        tv.tv_usec = 0;
        setsockopt(sock, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
        setsockopt(sock, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof(tv));

        if (connect(sock, rp->ai_addr, rp->ai_addrlen) == 0) {
            break;
        }
        last_err = errno;
        close(sock);
        sock = -1;
    }
    freeaddrinfo(res);
    *err_out = last_err;
    return sock;
}

static int send_connect_and_wait_connack(struct esp_mqtt_client *c, int fd, int *connack_rc_out, int *sock_err_out) {
    uint8_t flags = 0;
    if (!c->disable_clean_session) {
        flags |= 0x02U;
    }
    int has_will = (c->will_topic && c->will_topic[0] != '\0' && c->will_msg != NULL);
    if (has_will) {
        flags |= 0x04U;
        flags |= (uint8_t)((c->will_qos & 0x03) << 3);
        if (c->will_retain) {
            flags |= 0x20U;
        }
    }
    if (c->username && c->username[0] != '\0') {
        flags |= 0x80U;
    }
    if (c->password && c->password[0] != '\0') {
        flags |= 0x40U;
    }

    size_t cid_len = c->client_id ? strlen(c->client_id) : 0;
    size_t will_tlen = has_will ? strlen(c->will_topic) : 0;
    size_t will_mlen = has_will ? (size_t)(c->will_msg_len > 0 ? c->will_msg_len : (int)strlen(c->will_msg)) : 0;
    size_t user_len = (flags & 0x80U) ? strlen(c->username) : 0;
    size_t pass_len = (flags & 0x40U) ? strlen(c->password) : 0;

    size_t var_hdr_len = 2 + 4 + 1 + 1 + 2;
    size_t payload_len = 2 + cid_len;
    if (has_will) {
        payload_len += (2 + will_tlen) + (2 + will_mlen);
    }
    if (flags & 0x80U) {
        payload_len += (2 + user_len);
    }
    if (flags & 0x40U) {
        payload_len += (2 + pass_len);
    }

    size_t rem_len = var_hdr_len + payload_len;
    uint8_t rl[4];
    size_t rl_len = encode_rem_len(rem_len, rl);
    uint8_t *pkt = (uint8_t *)malloc(1 + rl_len + rem_len);
    if (!pkt) {
        *sock_err_out = ENOMEM;
        return -1;
    }

    size_t pos = 0;
    pkt[pos++] = 0x10U;
    memcpy(pkt + pos, rl, rl_len);
    pos += rl_len;
    pos += write_mqtt_str(pkt + pos, "MQTT");
    pkt[pos++] = 4; /* MQTT 3.1.1 */
    pkt[pos++] = flags;
    pkt[pos++] = (uint8_t)((c->keepalive >> 8) & 0xFFU);
    pkt[pos++] = (uint8_t)(c->keepalive & 0xFFU);

    pos += write_mqtt_bytes(pkt + pos, c->client_id ? c->client_id : "", cid_len);
    if (has_will) {
        pos += write_mqtt_bytes(pkt + pos, c->will_topic, will_tlen);
        pos += write_mqtt_bytes(pkt + pos, c->will_msg, will_mlen);
    }
    if (flags & 0x80U) {
        pos += write_mqtt_bytes(pkt + pos, c->username, user_len);
    }
    if (flags & 0x40U) {
        pos += write_mqtt_bytes(pkt + pos, c->password, pass_len);
    }

    int s_rc = send_all(fd, pkt, pos);
    free(pkt);
    if (s_rc != 0) {
        *sock_err_out = errno;
        return -1;
    }

    uint8_t first = 0;
    uint8_t *body = NULL;
    size_t body_len = 0;
    if (read_mqtt_packet(c, fd, &first, &body, &body_len, 0) != 0) {
        *sock_err_out = errno;
        return -1;
    }

    int rc = -1;
    if ((first >> 4) == 2 && body_len >= 2) {
        rc = body[1];
    }
    free(body);
    *connack_rc_out = rc;
    return (rc == 0) ? 0 : 1;
}

static void sleep_interruptible_ms(struct esp_mqtt_client *c, int total_ms) {
    int rem = total_ms;
    while (rem > 0 && !c->stop_requested) {
        int chunk = rem > 100 ? 100 : rem;
        vTaskDelay((TickType_t)chunk);
        rem -= chunk;
    }
}

static void *mqtt_worker_fn(void *arg) {
    struct esp_mqtt_client *c = (struct esp_mqtt_client *)arg;

    while (!c->stop_requested) {
        int sock_err = 0;
        int fd = tcp_connect_host(c->host, c->port, &sock_err);
        if (fd < 0) {
            esp_mqtt_error_codes_t ec = {1, 0, sock_err};
            esp_mqtt_event_t ev;
            memset(&ev, 0, sizeof(ev));
            ev.error_handle = &ec;
            dispatch_event(c, MQTT_EVENT_ERROR, &ev);
            sleep_interruptible_ms(c, 3000);
            continue;
        }

        int connack_rc = 0;
        int ack_status = send_connect_and_wait_connack(c, fd, &connack_rc, &sock_err);
        if (ack_status != 0) {
            close(fd);
            esp_mqtt_error_codes_t ec = {ack_status > 0 ? 2 : 1, connack_rc, sock_err};
            esp_mqtt_event_t ev;
            memset(&ev, 0, sizeof(ev));
            ev.error_handle = &ec;
            dispatch_event(c, MQTT_EVENT_ERROR, &ev);
            sleep_interruptible_ms(c, 3000);
            continue;
        }

        struct timeval tv;
        tv.tv_sec = 0;
        tv.tv_usec = 500000;
        setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));

        pthread_mutex_lock(&c->write_lock);
        c->sock = fd;
        c->connected = 1;
        pthread_mutex_unlock(&c->write_lock);

        esp_mqtt_event_t cev;
        memset(&cev, 0, sizeof(cev));
        dispatch_event(c, MQTT_EVENT_CONNECTED, &cev);

        int64_t last_ping_ms = esp_timer_get_time() / 1000LL;
        int64_t ping_interval_ms = (c->keepalive > 2) ? ((int64_t)c->keepalive * 500LL) : 25000LL;
        if (ping_interval_ms > 25000LL) {
            ping_interval_ms = 25000LL;
        }

        while (!c->stop_requested) {
            int64_t now_ms = esp_timer_get_time() / 1000LL;
            if (now_ms - last_ping_ms >= ping_interval_ms) {
                uint8_t pingreq[2] = {0xC0U, 0x00U};
                pthread_mutex_lock(&c->write_lock);
                int prc = (c->sock >= 0) ? send_all(c->sock, pingreq, sizeof(pingreq)) : -1;
                pthread_mutex_unlock(&c->write_lock);
                if (prc != 0) {
                    break;
                }
                last_ping_ms = now_ms;
            }

            uint8_t first = 0;
            uint8_t *body = NULL;
            size_t blen = 0;
            int rrc = read_mqtt_packet(c, fd, &first, &body, &blen, 1);
            if (rrc == 1) {
                continue;
            }
            if (rrc != 0) {
                break;
            }

            int ptype = first >> 4;
            if (ptype == 9 && blen >= 2) { /* SUBACK */
                esp_mqtt_event_t ev;
                memset(&ev, 0, sizeof(ev));
                ev.msg_id = (int)(((uint16_t)body[0] << 8) | (uint16_t)body[1]);
                dispatch_event(c, MQTT_EVENT_SUBSCRIBED, &ev);
            } else if (ptype == 3 && blen >= 2) { /* PUBLISH */
                int qos = (first >> 1) & 0x03;
                size_t tlen = ((size_t)body[0] << 8) | (size_t)body[1];
                if (2 + tlen <= blen) {
                    size_t pos = 2 + tlen;
                    int valid = 1;
                    int msg_id = 0;
                    if (qos > 0) {
                        if (pos + 2 <= blen) {
                            msg_id = (int)(((uint16_t)body[pos] << 8) | (uint16_t)body[pos + 1]);
                            uint8_t puback[4] = {0x40U, 0x02U, body[pos], body[pos + 1]};
                            pos += 2;
                            pthread_mutex_lock(&c->write_lock);
                            if (c->sock >= 0) {
                                send_all(c->sock, puback, sizeof(puback));
                            }
                            pthread_mutex_unlock(&c->write_lock);
                        } else {
                            valid = 0;
                        }
                    }
                    if (valid) {
                        size_t plen = blen - pos;
                        esp_mqtt_event_t ev;
                        memset(&ev, 0, sizeof(ev));
                        ev.topic = (char *)(body + 2);
                        ev.topic_len = (int)tlen;
                        ev.data = (char *)(body + pos);
                        ev.data_len = (int)plen;
                        ev.total_data_len = (int)plen;
                        ev.current_data_offset = 0;
                        ev.msg_id = msg_id;
                        dispatch_event(c, MQTT_EVENT_DATA, &ev);
                    }
                }
            }
            free(body);
        }

        pthread_mutex_lock(&c->write_lock);
        c->connected = 0;
        if (c->sock >= 0) {
            close(c->sock);
            c->sock = -1;
        }
        pthread_mutex_unlock(&c->write_lock);

        esp_mqtt_event_t dev;
        memset(&dev, 0, sizeof(dev));
        dispatch_event(c, MQTT_EVENT_DISCONNECTED, &dev);

        if (!c->stop_requested) {
            sleep_interruptible_ms(c, 3000);
        }
    }

    return NULL;
}

esp_mqtt_client_handle_t esp_mqtt_client_init(const esp_mqtt_client_config_t *config) {
    if (!config) {
        return NULL;
    }
    struct esp_mqtt_client *c = (struct esp_mqtt_client *)calloc(1, sizeof(struct esp_mqtt_client));
    if (!c) {
        return NULL;
    }
    c->sock = -1;
    c->next_pkt_id = 1;
    pthread_mutex_init(&c->write_lock, NULL);

#if ESP_IDF_VERSION >= ESP_IDF_VERSION_VAL(5, 0, 0)
    const char *uri = config->broker.address.uri;
    const char *cid = config->credentials.client_id;
    const char *user = config->credentials.username;
    const char *pass = config->credentials.authentication.password;
    const char *wtopic = config->session.last_will.topic;
    const char *wmsg = config->session.last_will.msg;
    int wlen = config->session.last_will.msg_len;
    int wqos = config->session.last_will.qos;
    int wret = config->session.last_will.retain;
    bool dcs = config->session.disable_clean_session;
    int ka = config->session.keepalive;
#else
    const char *uri = config->uri;
    const char *cid = config->client_id;
    const char *user = config->username;
    const char *pass = config->password;
    const char *wtopic = config->lwt_topic;
    const char *wmsg = config->lwt_msg;
    int wlen = config->lwt_msg_len;
    int wqos = config->lwt_qos;
    int wret = config->lwt_retain;
    bool dcs = config->disable_clean_session;
    int ka = config->keepalive;
#endif

    if (parse_mqtt_uri(uri, &c->host, &c->port) != 0) {
        pthread_mutex_destroy(&c->write_lock);
        free(c);
        return NULL;
    }
    c->client_id = shim_strdup(cid);
    c->username = shim_strdup(user);
    c->password = shim_strdup(pass);
    c->will_topic = shim_strdup(wtopic);
    c->will_msg = shim_strdup(wmsg);
    c->will_msg_len = wlen;
    c->will_qos = wqos;
    c->will_retain = wret;
    c->disable_clean_session = dcs;
    c->keepalive = (uint16_t)(ka > 0 ? ka : 60);

    return c;
}

esp_err_t esp_mqtt_client_register_event(
    esp_mqtt_client_handle_t client,
    esp_mqtt_event_id_t event,
    esp_event_handler_t event_handler,
    void *event_handler_arg
) {
    (void)event;
    if (!client) {
        return ESP_FAIL;
    }
    client->handler = event_handler;
    client->handler_arg = event_handler_arg;
    return ESP_OK;
}

esp_err_t esp_mqtt_client_start(esp_mqtt_client_handle_t client) {
    if (!client || client->worker_started) {
        return ESP_ERR_INVALID_STATE;
    }
    client->stop_requested = 0;
    if (pthread_create(&client->worker, NULL, mqtt_worker_fn, client) != 0) {
        return ESP_FAIL;
    }
    client->worker_started = 1;
    return ESP_OK;
}

esp_err_t esp_mqtt_client_stop(esp_mqtt_client_handle_t client) {
    if (!client) {
        return ESP_FAIL;
    }
    client->stop_requested = 1;
    pthread_mutex_lock(&client->write_lock);
    if (client->sock >= 0) {
        if (client->connected) {
            uint8_t disc[2] = {0xE0U, 0x00U};
            send_all(client->sock, disc, sizeof(disc));
        }
        shutdown(client->sock, SHUT_RDWR);
    }
    pthread_mutex_unlock(&client->write_lock);

    if (client->worker_started) {
        pthread_join(client->worker, NULL);
        client->worker_started = 0;
    }
    return ESP_OK;
}

esp_err_t esp_mqtt_client_destroy(esp_mqtt_client_handle_t client) {
    if (!client) {
        return ESP_FAIL;
    }
    if (client->worker_started) {
        esp_mqtt_client_stop(client);
    }
    pthread_mutex_destroy(&client->write_lock);
    free(client->host);
    free(client->client_id);
    free(client->username);
    free(client->password);
    free(client->will_topic);
    free(client->will_msg);
    free(client);
    return ESP_OK;
}

int esp_mqtt_client_subscribe(esp_mqtt_client_handle_t client, const char *topic, int qos) {
    if (!client || !topic) {
        return -1;
    }
    uint16_t pid = alloc_pkt_id(client);
    size_t tlen = strlen(topic);
    size_t body_len = 2 + (2 + tlen) + 1;
    uint8_t rl[4];
    size_t rl_len = encode_rem_len(body_len, rl);
    uint8_t *pkt = (uint8_t *)malloc(1 + rl_len + body_len);
    if (!pkt) {
        return -1;
    }

    size_t pos = 0;
    pkt[pos++] = 0x82U;
    memcpy(pkt + pos, rl, rl_len);
    pos += rl_len;
    pkt[pos++] = (uint8_t)((pid >> 8) & 0xFFU);
    pkt[pos++] = (uint8_t)(pid & 0xFFU);
    pos += write_mqtt_bytes(pkt + pos, topic, tlen);
    pkt[pos++] = (uint8_t)(qos & 0x03);

    pthread_mutex_lock(&client->write_lock);
    int rc = (client->sock >= 0 && client->connected) ? send_all(client->sock, pkt, pos) : -1;
    pthread_mutex_unlock(&client->write_lock);
    free(pkt);
    return (rc == 0) ? (int)pid : -1;
}

int esp_mqtt_client_publish(
    esp_mqtt_client_handle_t client,
    const char *topic,
    const char *data,
    int len,
    int qos,
    int retain
) {
    if (!client || !topic) {
        return -1;
    }
    size_t plen = (len > 0) ? (size_t)len : (data ? strlen(data) : 0);
    size_t tlen = strlen(topic);
    size_t rem_len = (2 + tlen) + (qos > 0 ? 2U : 0U) + plen;
    uint8_t rl[4];
    size_t rl_len = encode_rem_len(rem_len, rl);
    uint8_t *pkt = (uint8_t *)malloc(1 + rl_len + rem_len);
    if (!pkt) {
        return -1;
    }

    uint16_t pid = (qos > 0) ? alloc_pkt_id(client) : 0;
    size_t pos = 0;
    uint8_t hdr = 0x30U | (uint8_t)((qos & 0x03) << 1) | (retain ? 0x01U : 0x00U);
    pkt[pos++] = hdr;
    memcpy(pkt + pos, rl, rl_len);
    pos += rl_len;
    pos += write_mqtt_bytes(pkt + pos, topic, tlen);
    if (qos > 0) {
        pkt[pos++] = (uint8_t)((pid >> 8) & 0xFFU);
        pkt[pos++] = (uint8_t)(pid & 0xFFU);
    }
    if (plen > 0 && data) {
        memcpy(pkt + pos, data, plen);
        pos += plen;
    }

    pthread_mutex_lock(&client->write_lock);
    int rc = (client->sock >= 0 && client->connected) ? send_all(client->sock, pkt, pos) : -1;
    pthread_mutex_unlock(&client->write_lock);
    free(pkt);
    return (rc == 0) ? (int)pid : -1;
}
