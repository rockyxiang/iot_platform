# 设备与硬件模拟器 (`simulators/`)

本目录包含用于联调测试的设备模拟器，按实现语言划分为 `python/` 和 `c/`。

---

## 1. Python 模拟器 (`simulators/python/`)

零外部依赖（仅使用 Python 标准库）：

- **`device_simulator.py`**：直连 MQTT（VerneMQ）的标准物模型（TSL v1.0）设备模拟器，支持上线状态、LWT 遗嘱、GPS 属性上报、`rid_detected` / `device_fault` 事件上报及下行服务响应。
  ```bash
  # 持续上报（默认演示设备 esp32_rid_detector:866123456789012）
  python3 simulators/python/device_simulator.py

  # 上报 2 轮后退出
  python3 simulators/python/device_simulator.py --count 2

  # 上报 1 轮并附带硬件故障事件
  python3 simulators/python/device_simulator.py --count 1 --send-fault
  ```
- **`esp32_tcp_simulator.py`**：模拟现场 ESP32 硬件本地 TCP `8888`（数据口）与 `8889`（控制口），配合边缘网关 `edge-gateway` 联调使用。
  ```bash
  python3 simulators/python/esp32_tcp_simulator.py --sn 866123456789012
  ```

---

## 2. C 语言模拟器 (`simulators/c/`)

- **`device_simulator.c`**：基于 ESP-IDF `esp_mqtt` 的标准物模型实现，配套 `host_idf_shim/` 可直接在 macOS / Linux 宿主机编译运行。
- **`esp32_tcp_simulator.c`**：原生 C 语言实现的硬件本地 TCP `8888/8889` 模拟器。

### 编译与清理

```bash
# 编译生成 simulators/c/bin/device_simulator 与 simulators/c/bin/esp32_tcp_simulator
make -C simulators/c all

# 清理编译产物
make -C simulators/c clean
```
