#define _POSIX_C_SOURCE 200809L

#include <errno.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

#include "esp_err.h"

esp_err_t device_simulator_start(void);
void device_simulator_stop(void);

static volatile sig_atomic_t g_stop = 0;

static void handle_sig(int sig) {
    (void)sig;
    g_stop = 1;
}

static int64_t now_mono_ms(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (int64_t)ts.tv_sec * 1000LL + (int64_t)(ts.tv_nsec / 1000000LL);
}

int main(int argc, char **argv) {
    setvbuf(stdout, NULL, _IOLBF, 0);
    signal(SIGPIPE, SIG_IGN);

    struct sigaction sa;
    memset(&sa, 0, sizeof(sa));
    sa.sa_handler = handle_sig;
    sigemptyset(&sa.sa_mask);
    sigaction(SIGINT, &sa, NULL);
    sigaction(SIGTERM, &sa, NULL);

    int duration_sec = 0;
    for (int i = 1; i < argc; i++) {
        if (strcmp(argv[i], "-h") == 0 || strcmp(argv[i], "--help") == 0) {
            printf("Usage: %s [--duration <sec>]\n"
                   "Host runner for ESP-IDF esp_mqtt device_simulator.c\n",
                   argv[0]);
            return 0;
        } else if (strcmp(argv[i], "--duration") == 0 && i + 1 < argc) {
            duration_sec = atoi(argv[++i]);
        } else {
            fprintf(stderr, "Unknown option: %s\n", argv[i]);
            return 2;
        }
    }

    esp_err_t err = device_simulator_start();
    if (err != ESP_OK) {
        fprintf(stderr, "device_simulator_start failed: %d\n", err);
        return 1;
    }

    int64_t start_ms = now_mono_ms();
    while (!g_stop) {
        if (duration_sec > 0 && (now_mono_ms() - start_ms) >= (int64_t)duration_sec * 1000LL) {
            break;
        }
        struct timespec req = {0, 100000000L};
        nanosleep(&req, NULL);
    }

    device_simulator_stop();
    return 0;
}
