CC ?= cc
CFLAGS ?= -std=c11 -O2 -Wall -Wextra -pthread
LDFLAGS ?= -lm -pthread

# device_simulator.c uses ESP-IDF's esp_mqtt component (mqtt_client.h).
# host_idf_shim/ provides a lightweight macOS/Linux host compatibility layer
# so device_simulator.c can also be compiled and executed directly on the host.
BIN_DIR := bin
TARGETS := $(BIN_DIR)/esp32_tcp_simulator $(BIN_DIR)/device_simulator

.PHONY: all clean esp32_tcp_simulator device_simulator

all: $(TARGETS)

esp32_tcp_simulator: $(BIN_DIR)/esp32_tcp_simulator

device_simulator: $(BIN_DIR)/device_simulator

$(BIN_DIR):
	mkdir -p $(BIN_DIR)

$(BIN_DIR)/esp32_tcp_simulator: esp32_tcp_simulator.c | $(BIN_DIR)
	$(CC) $(CFLAGS) -o $@ $< $(LDFLAGS)

$(BIN_DIR)/device_simulator: device_simulator.c host_idf_shim/host_idf_shim.c host_idf_shim/host_main.c | $(BIN_DIR)
	$(CC) $(CFLAGS) -Ihost_idf_shim -o $@ $^ $(LDFLAGS)

clean:
	rm -rf $(BIN_DIR)
