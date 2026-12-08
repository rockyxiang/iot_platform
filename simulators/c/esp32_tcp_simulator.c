#define _POSIX_C_SOURCE 200809L

#include <arpa/inet.h>
#include <ctype.h>
#include <errno.h>
#include <math.h>
#include <netinet/in.h>
#include <poll.h>
#include <pthread.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/time.h>
#include <time.h>
#include <unistd.h>

#ifndef M_PI
#define M_PI 3.14159265358979323846
#endif

static volatile sig_atomic_t g_stop = 0;

static void handle_signal(int sig) {
    (void)sig;
    g_stop = 1;
}

typedef struct {
    char sn[128];
    int data_port;
    int ctrl_port;
    pthread_mutex_t state_lock;
    int gps_interval_ms;
    char sources_json[256];
} sim_config_t;

typedef struct {
    int fd;
    char peer[64];
    sim_config_t *cfg;
} client_ctx_t;

static int64_t monotonic_ms(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (int64_t)ts.tv_sec * 1000LL + (int64_t)(ts.tv_nsec / 1000000LL);
}

static int64_t realtime_ms(void) {
    struct timespec ts;
    clock_gettime(CLOCK_REALTIME, &ts);
    return (int64_t)ts.tv_sec * 1000LL + (int64_t)(ts.tv_nsec / 1000000LL);
}

static void sleep_ms_interruptible(int total_ms) {
    int remaining = total_ms;
    while (remaining > 0 && !g_stop) {
        int chunk = remaining > 100 ? 100 : remaining;
        struct timespec req;
        req.tv_sec = chunk / 1000;
        req.tv_nsec = (long)(chunk % 1000) * 1000000L;
        nanosleep(&req, NULL);
        remaining -= chunk;
    }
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

static void json_escape(const char *src, char *dst, size_t dst_sz) {
    size_t j = 0;
    if (dst_sz == 0) {
        return;
    }
    for (size_t i = 0; src[i] != '\0' && j + 1 < dst_sz; i++) {
        unsigned char c = (unsigned char)src[i];
        if (c == '"' || c == '\\') {
            if (j + 2 >= dst_sz) break;
            dst[j++] = '\\';
            dst[j++] = (char)c;
        } else if (c == '\n') {
            if (j + 2 >= dst_sz) break;
            dst[j++] = '\\';
            dst[j++] = 'n';
        } else if (c == '\r') {
            if (j + 2 >= dst_sz) break;
            dst[j++] = '\\';
            dst[j++] = 'r';
        } else if (c == '\t') {
            if (j + 2 >= dst_sz) break;
            dst[j++] = '\\';
            dst[j++] = 't';
        } else if (c < 0x20) {
            if (j + 6 >= dst_sz) break;
            j += (size_t)snprintf(dst + j, dst_sz - j, "\\u%04x", c);
        } else {
            dst[j++] = (char)c;
        }
    }
    dst[j] = '\0';
}

static const char *skip_ws(const char *p) {
    while (*p && isspace((unsigned char)*p)) {
        p++;
    }
    return p;
}

static const char *find_json_key(const char *json, const char *key) {
    char pat[128];
    snprintf(pat, sizeof(pat), "\"%s\"", key);
    size_t pat_len = strlen(pat);

    const char *p = json;
    int in_str = 0;
    while (*p) {
        if (*p == '\\' && in_str && p[1] != '\0') {
            p += 2;
            continue;
        }
        if (*p == '"') {
            if (!in_str && strncmp(p, pat, pat_len) == 0) {
                const char *after = skip_ws(p + pat_len);
                if (*after == ':') {
                    return skip_ws(after + 1);
                }
            }
            in_str = !in_str;
        }
        p++;
    }
    return NULL;
}

static int json_get_string(const char *json, const char *key, char *out, size_t out_sz) {
    const char *val = find_json_key(json, key);
    if (!val || *val != '"') {
        return -1;
    }
    val++;
    size_t j = 0;
    while (*val && *val != '"') {
        if (*val == '\\' && val[1] != '\0') {
            val++;
            char c = *val;
            if (c == 'n') c = '\n';
            else if (c == 'r') c = '\r';
            else if (c == 't') c = '\t';
            if (j + 1 < out_sz) out[j++] = c;
            val++;
        } else {
            if (j + 1 < out_sz) out[j++] = *val;
            val++;
        }
    }
    if (*val != '"') {
        return -1;
    }
    out[j] = '\0';
    return 0;
}

static int json_get_int(const char *json, const char *key, int *out) {
    const char *val = find_json_key(json, key);
    if (!val) {
        return -1;
    }
    if (*val != '-' && !isdigit((unsigned char)*val)) {
        return -1;
    }
    char *endptr = NULL;
    long v = strtol(val, &endptr, 10);
    if (endptr == val) {
        return -1;
    }
    *out = (int)v;
    return 0;
}

static int json_get_array(const char *json, const char *key, char *out, size_t out_sz) {
    const char *val = find_json_key(json, key);
    if (!val || *val != '[') {
        return -1;
    }
    const char *p = val;
    int depth = 0;
    int in_str = 0;
    while (*p) {
        if (*p == '\\' && in_str && p[1] != '\0') {
            p += 2;
            continue;
        }
        if (*p == '"') {
            in_str = !in_str;
        } else if (!in_str) {
            if (*p == '[') {
                depth++;
            } else if (*p == ']') {
                depth--;
                if (depth == 0) {
                    size_t len = (size_t)(p - val + 1);
                    if (len >= out_sz) {
                        return -1;
                    }
                    memcpy(out, val, len);
                    out[len] = '\0';
                    return 0;
                }
            }
        }
        p++;
    }
    return -1;
}

static void *handle_data_client(void *arg) {
    client_ctx_t *ctx = (client_ctx_t *)arg;
    int fd = ctx->fd;
    sim_config_t *cfg = ctx->cfg;
    char peer[64];
    snprintf(peer, sizeof(peer), "%s", ctx->peer);
    free(ctx);

    printf("[%d] Edge gateway connected from %s\n", cfg->data_port, peer);

    char sn_esc[256];
    json_escape(cfg->sn, sn_esc, sizeof(sn_esc));

    long step = 0;
    char buf[4096];

    while (!g_stop) {
        int angle = (int)((step * 10) % 360);
        double rad = (double)angle * M_PI / 180.0;
        double lon = 113.8765335 + 0.001 * cos(rad);
        double lat = 22.7364902 + 0.001 * sin(rad);
        int64_t cap_ms = monotonic_ms();
        int64_t ts_ms = realtime_ms();

        int n = snprintf(
            buf, sizeof(buf),
            "{\"SN\":\"%s\",\"rid\":{\"standard\":\"GB 46750-2025\",\"source_type\":\"wifi\","
            "\"channel\":6,\"channel_desc\":\"2.4GHz\",\"capture_time_ms\":%lld,"
            "\"source_mac\":\"8C:1E:D9:3B:AE:1D\",\"rssi_dbm\":-71,\"protocol_version\":\"V1.0\","
            "\"serial_number\":\"1581F8HGX261H00A1CJ1\",\"drone_model\":\"Matrice 4TD\","
            "\"real_name_registration\":null,\"operation_category\":\"开放类\",\"drone_class\":\"轻型\","
            "\"gcs\":{\"type\":\"地面控制站\",\"longitude\":113.8762366,\"latitude\":22.7441417,\"altitude\":49.5},"
            "\"drone\":{\"longitude\":%.7f,\"latitude\":%.7f,\"track_angle\":%.1f,"
            "\"ground_speed\":10.9,\"relative_altitude\":118.0,\"vertical_speed\":0.0,"
            "\"altitude\":168.0,\"barometric_altitude\":124.0},"
            "\"status\":{\"operation_status\":\"空中\",\"coordinate_system\":\"WGS-84\","
            "\"horizontal_accuracy\":12,\"vertical_accuracy\":2,\"speed_accuracy\":4},"
            "\"timestamp_ms\":%lld,\"timestamp_accuracy\":1}}\n",
            sn_esc, (long long)cap_ms, lon, lat, (double)angle, (long long)ts_ms);

        if (n < 0 || (size_t)n >= sizeof(buf)) {
            fprintf(stderr, "[%d] RID message buffer overflow\n", cfg->data_port);
            break;
        }
        if (send_all(fd, buf, (size_t)n) != 0) {
            printf("[%d] Client %s disconnected: %s\n", cfg->data_port, peer, strerror(errno));
            break;
        }

        if (step % 5 == 0) {
            time_t now = time(NULL);
            struct tm utc_tm;
            gmtime_r(&now, &utc_tm);
            char time_str[16];
            char date_str[16];
            strftime(time_str, sizeof(time_str), "%H%M%S.00", &utc_tm);
            strftime(date_str, sizeof(date_str), "%Y-%m-%d", &utc_tm);

            int gn = snprintf(
                buf, sizeof(buf),
                "{\"SN\":\"%s\",\"gps\":{\"time\":\"%s\",\"date\":\"%s\","
                "\"lat\":22.7499338,\"lon\":113.8866923,\"alt_m\":86.0,\"geoid_m\":-3.1,"
                "\"speed_kmh\":0.249,\"course_deg\":120.0,\"fixq\":1,\"sats\":12,\"hdop\":0.95}}\n",
                sn_esc, time_str, date_str);

            if (gn < 0 || (size_t)gn >= sizeof(buf) || send_all(fd, buf, (size_t)gn) != 0) {
                printf("[%d] Client %s disconnected: %s\n", cfg->data_port, peer, strerror(errno));
                break;
            }
        }

        step++;
        sleep_ms_interruptible(1000);
    }

    close(fd);
    return NULL;
}

static void *handle_ctrl_client(void *arg) {
    client_ctx_t *ctx = (client_ctx_t *)arg;
    int fd = ctx->fd;
    sim_config_t *cfg = ctx->cfg;
    char peer[64];
    snprintf(peer, sizeof(peer), "%s", ctx->peer);
    free(ctx);

    struct timeval tv;
    tv.tv_sec = 5;
    tv.tv_usec = 0;
    setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));

    char req[4096];
    size_t total = 0;
    int found_nl = 0;
    while (total + 1 < sizeof(req)) {
        ssize_t n = recv(fd, req + total, sizeof(req) - 1 - total, 0);
        if (n < 0) {
            if (errno == EINTR) {
                continue;
            }
            break;
        }
        if (n == 0) {
            break;
        }
        for (ssize_t i = 0; i < n; i++) {
            if (req[total + (size_t)i] == '\n') {
                found_nl = 1;
                break;
            }
        }
        total += (size_t)n;
        if (found_nl) {
            break;
        }
    }
    req[total] = '\0';

    /* Trim leading and trailing whitespace */
    char *start = req;
    while (*start && isspace((unsigned char)*start)) {
        start++;
    }
    size_t len = strlen(start);
    while (len > 0 && isspace((unsigned char)start[len - 1])) {
        start[--len] = '\0';
    }

    if (len == 0) {
        close(fd);
        return NULL;
    }

    char resp[2048];
    char cmd[64] = {0};

    if (start[0] != '{' || start[len - 1] != '}' || json_get_string(start, "cmd", cmd, sizeof(cmd)) != 0) {
        snprintf(resp, sizeof(resp), "{\"ok\":false,\"err\":\"invalid json\"}\n");
        send_all(fd, resp, strlen(resp));
        close(fd);
        return NULL;
    }

    printf("[%d] Received cmd from %s: %s\n", cfg->ctrl_port, peer, start);

    char cmd_esc[128];
    json_escape(cmd, cmd_esc, sizeof(cmd_esc));

    if (strcmp(cmd, "set_gps") == 0) {
        int interval = 0;
        pthread_mutex_lock(&cfg->state_lock);
        if (json_get_int(start, "interval_ms", &interval) == 0) {
            cfg->gps_interval_ms = interval;
        }
        int cur_interval = cfg->gps_interval_ms;
        pthread_mutex_unlock(&cfg->state_lock);

        snprintf(resp, sizeof(resp),
                 "{\"ok\":true,\"cmd\":\"set_gps\",\"interval_ms\":%d}\n", cur_interval);
    } else if (strcmp(cmd, "set_sources") == 0) {
        char arr[256];
        pthread_mutex_lock(&cfg->state_lock);
        if (json_get_array(start, "sources", arr, sizeof(arr)) == 0) {
            snprintf(cfg->sources_json, sizeof(cfg->sources_json), "%s", arr);
        }
        char cur_sources[256];
        snprintf(cur_sources, sizeof(cur_sources), "%s", cfg->sources_json);
        pthread_mutex_unlock(&cfg->state_lock);

        snprintf(resp, sizeof(resp),
                 "{\"ok\":true,\"cmd\":\"set_sources\",\"sources\":%s}\n", cur_sources);
    } else if (strcmp(cmd, "get_info") == 0) {
        char sn_esc[256];
        json_escape(cfg->sn, sn_esc, sizeof(sn_esc));

        pthread_mutex_lock(&cfg->state_lock);
        int cur_interval = cfg->gps_interval_ms;
        char cur_sources[256];
        snprintf(cur_sources, sizeof(cur_sources), "%s", cfg->sources_json);
        pthread_mutex_unlock(&cfg->state_lock);

        snprintf(resp, sizeof(resp),
                 "{\"ok\":true,\"cmd\":\"get_info\",\"SN\":\"%s\",\"mac\":\"02:11:22:33:44:55\","
                 "\"ip\":\"192.168.1.20\",\"data_port\":%d,\"gps_interval_ms\":%d,\"sources\":%s}\n",
                 sn_esc, cfg->data_port, cur_interval, cur_sources);
    } else {
        snprintf(resp, sizeof(resp), "{\"ok\":true,\"cmd\":\"%s\"}\n", cmd_esc);
    }

    send_all(fd, resp, strlen(resp));
    close(fd);
    return NULL;
}

static int create_listen_socket(int port) {
    int srv = socket(AF_INET, SOCK_STREAM, 0);
    if (srv < 0) {
        perror("socket");
        return -1;
    }
    int yes = 1;
    setsockopt(srv, SOL_SOCKET, SO_REUSEADDR, &yes, sizeof(yes));

    struct sockaddr_in addr;
    memset(&addr, 0, sizeof(addr));
    addr.sin_family = AF_INET;
    addr.sin_addr.s_addr = htonl(INADDR_ANY);
    addr.sin_port = htons((uint16_t)port);

    if (bind(srv, (struct sockaddr *)&addr, sizeof(addr)) != 0) {
        perror("bind");
        close(srv);
        return -1;
    }
    if (listen(srv, 16) != 0) {
        perror("listen");
        close(srv);
        return -1;
    }
    return srv;
}

static void accept_and_spawn(int listen_fd, sim_config_t *cfg, void *(*handler)(void *)) {
    struct sockaddr_in cli_addr;
    socklen_t cli_len = sizeof(cli_addr);
    int cfd = accept(listen_fd, (struct sockaddr *)&cli_addr, &cli_len);
    if (cfd < 0) {
        return;
    }
    client_ctx_t *ctx = (client_ctx_t *)calloc(1, sizeof(client_ctx_t));
    if (!ctx) {
        close(cfd);
        return;
    }
    ctx->fd = cfd;
    ctx->cfg = cfg;

    char ip_buf[INET_ADDRSTRLEN] = "0.0.0.0";
    inet_ntop(AF_INET, &cli_addr.sin_addr, ip_buf, sizeof(ip_buf));
    snprintf(ctx->peer, sizeof(ctx->peer), "%s:%u", ip_buf, (unsigned)ntohs(cli_addr.sin_port));

    pthread_t tid;
    pthread_attr_t attr;
    pthread_attr_init(&attr);
    pthread_attr_setdetachstate(&attr, PTHREAD_CREATE_DETACHED);
    if (pthread_create(&tid, &attr, handler, ctx) != 0) {
        close(cfd);
        free(ctx);
    }
    pthread_attr_destroy(&attr);
}

static void print_usage(const char *prog) {
    printf("Usage: %s [options]\n"
           "ESP32-S3/C3 Native TCP 8888/8889 Hardware Simulator (C11)\n\n"
           "Options:\n"
           "  --sn <sn>           Device serial number (default: 866123456789012)\n"
           "  --data-port <port>  TCP data port (default: 8888)\n"
           "  --ctrl-port <port>  TCP control port (default: 8889)\n"
           "  -h, --help          Show this help message\n",
           prog);
}

int main(int argc, char **argv) {
    setvbuf(stdout, NULL, _IOLBF, 0);
    signal(SIGPIPE, SIG_IGN);

    struct sigaction sa;
    memset(&sa, 0, sizeof(sa));
    sa.sa_handler = handle_signal;
    sigemptyset(&sa.sa_mask);
    sigaction(SIGINT, &sa, NULL);
    sigaction(SIGTERM, &sa, NULL);

    sim_config_t cfg;
    memset(&cfg, 0, sizeof(cfg));
    snprintf(cfg.sn, sizeof(cfg.sn), "%s", "10001");
    cfg.data_port = 8888;
    cfg.ctrl_port = 8889;
    cfg.gps_interval_ms = 5000;
    snprintf(cfg.sources_json, sizeof(cfg.sources_json), "%s", "[\"rid\", \"gps\"]");
    pthread_mutex_init(&cfg.state_lock, NULL);

    for (int i = 1; i < argc; i++) {
        if (strcmp(argv[i], "-h") == 0 || strcmp(argv[i], "--help") == 0) {
            print_usage(argv[0]);
            return 0;
        } else if (strcmp(argv[i], "--sn") == 0 && i + 1 < argc) {
            snprintf(cfg.sn, sizeof(cfg.sn), "%s", argv[++i]);
        } else if (strcmp(argv[i], "--data-port") == 0 && i + 1 < argc) {
            cfg.data_port = atoi(argv[++i]);
        } else if (strcmp(argv[i], "--ctrl-port") == 0 && i + 1 < argc) {
            cfg.ctrl_port = atoi(argv[++i]);
        } else {
            fprintf(stderr, "Unknown or incomplete option: %s\n", argv[i]);
            print_usage(argv[0]);
            return 2;
        }
    }

    int data_fd = create_listen_socket(cfg.data_port);
    if (data_fd < 0) {
        return 1;
    }
    int ctrl_fd = create_listen_socket(cfg.ctrl_port);
    if (ctrl_fd < 0) {
        close(data_fd);
        return 1;
    }

    printf("ESP32 Simulator [%s] listening on TCP :%d\n", cfg.sn, cfg.data_port);
    printf("ESP32 Simulator [%s] listening on TCP :%d\n", cfg.sn, cfg.ctrl_port);

    struct pollfd pfds[2];
    pfds[0].fd = data_fd;
    pfds[0].events = POLLIN;
    pfds[1].fd = ctrl_fd;
    pfds[1].events = POLLIN;

    while (!g_stop) {
        int rc = poll(pfds, 2, 200);
        if (rc < 0) {
            if (errno == EINTR) {
                continue;
            }
            break;
        }
        if (rc == 0) {
            continue;
        }
        if (pfds[0].revents & POLLIN) {
            accept_and_spawn(data_fd, &cfg, handle_data_client);
        }
        if (pfds[1].revents & POLLIN) {
            accept_and_spawn(ctrl_fd, &cfg, handle_ctrl_client);
        }
    }

    close(data_fd);
    close(ctrl_fd);
    pthread_mutex_destroy(&cfg.state_lock);
    printf("ESP32 Simulator [%s] stopped\n", cfg.sn);
    return 0;
}
