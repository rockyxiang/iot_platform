#!/usr/bin/env python3
"""
ESP32-S3/C3 侦测终端标准物模型（TSL v1.0）MQTT 联调模拟器（零外部依赖，仅用 Python 标准库）

认证格式（一机一密）：
  client_id = {productKey}:{deviceKey}
  username  = {productKey}&{deviceKey}
  password  = device_secret

标准物模型 Topic：
  - 状态/遗嘱：sys/{pk}/{dk}/thing/status
  - 属性上报 ：sys/{pk}/{dk}/thing/property/post
  - 事件上报 ：sys/{pk}/{dk}/thing/event/{eventId}/post
  - 服务下发 ：sys/{pk}/{dk}/thing/service/{serviceId}/invoke
  - 服务回执 ：sys/{pk}/{dk}/thing/service/{serviceId}/reply

使用示例：
  python3 simulators/python/device_simulator.py                  # 持续上报（默认演示设备 866123456789012）
  python3 simulators/python/device_simulator.py --count 2        # 上报 2 轮后退出
  python3 simulators/python/device_simulator.py --count 1 --send-fault
"""

from __future__ import annotations

import argparse
import json
import math
import socket
import struct
import threading
import time


# ================= 纯标准库 MQTT 3.1.1 客户端 =================
def _encode_str(s: str) -> bytes:
    b = s.encode("utf-8")
    return struct.pack("!H", len(b)) + b


def _encode_remaining_length(n: int) -> bytes:
    out = bytearray()
    while True:
        digit = n % 128
        n //= 128
        if n > 0:
            digit |= 0x80
        out.append(digit)
        if n == 0:
            break
    return bytes(out)


def _read_exact(sock: socket.socket, n: int) -> bytes:
    buf = bytearray()
    while len(buf) < n:
        chunk = sock.recv(n - len(buf))
        if not chunk:
            raise EOFError("MQTT socket closed")
        buf.extend(chunk)
    return bytes(buf)


def _read_packet(sock: socket.socket):
    first = _read_exact(sock, 1)[0]
    mult = 1
    rem = 0
    while True:
        b = _read_exact(sock, 1)[0]
        rem += (b & 127) * mult
        if (b & 128) == 0:
            break
        mult *= 128
    payload = _read_exact(sock, rem) if rem > 0 else b""
    return first, payload


class StdlibMqttClient:
    def __init__(self, host: str, port: int):
        self.host = host
        self.port = port
        self.sock: socket.socket | None = None
        self._pkt_id = 1
        self._lock = threading.Lock()
        self._stop = threading.Event()
        self._thread: threading.Thread | None = None

    def _next_pkt_id(self) -> int:
        with self._lock:
            pid = self._pkt_id
            self._pkt_id = (self._pkt_id % 65535) + 1
            return pid

    def connect(
        self,
        client_id: str,
        username: str,
        password: str,
        keepalive: int = 60,
        will_topic: str | None = None,
        will_payload: str | None = None,
    ) -> int:
        self.sock = socket.create_connection((self.host, self.port), timeout=5)
        # flags: Username(0x80) | Password(0x40) | CleanSession(0x02)
        flags = 0xC2
        payload = _encode_str(client_id)
        if will_topic and will_payload is not None:
            # Will Flag(0x04) | Will QoS 1(0x08)
            flags |= 0x0C
            payload += _encode_str(will_topic) + _encode_str(will_payload)
        payload += _encode_str(username) + _encode_str(password)

        var_hdr = _encode_str("MQTT") + bytes([4, flags]) + struct.pack("!H", keepalive)
        pkt = bytes([0x10]) + _encode_remaining_length(len(var_hdr) + len(payload)) + var_hdr + payload
        self.sock.sendall(pkt)
        first, body = _read_packet(self.sock)
        if (first >> 4) != 2 or len(body) < 2:
            raise RuntimeError(f"Unexpected CONNACK packet: {first:#x}")
        return body[1]

    def subscribe(self, topic: str, qos: int = 1) -> bool:
        pid = self._next_pkt_id()
        body = struct.pack("!H", pid) + _encode_str(topic) + bytes([qos])
        pkt = bytes([0x82]) + _encode_remaining_length(len(body)) + body
        with self._lock:
            self.sock.sendall(pkt)
        first, _ = _read_packet(self.sock)
        return (first >> 4) == 9

    def publish(self, topic: str, payload_obj, qos: int = 1):
        data = (
            json.dumps(payload_obj, ensure_ascii=False).encode("utf-8")
            if isinstance(payload_obj, (dict, list))
            else str(payload_obj).encode("utf-8")
        )
        hdr = _encode_str(topic)
        if qos == 1:
            hdr += struct.pack("!H", self._next_pkt_id())
            first_byte = 0x32
        else:
            first_byte = 0x30
        pkt = bytes([first_byte]) + _encode_remaining_length(len(hdr) + len(data)) + hdr + data
        with self._lock:
            self.sock.sendall(pkt)

    def start_loop(self, on_message):
        self.sock.settimeout(0.5)
        last_ping = time.monotonic()

        def run():
            nonlocal last_ping
            while not self._stop.is_set():
                if time.monotonic() - last_ping >= 25:
                    try:
                        with self._lock:
                            self.sock.sendall(bytes([0xC0, 0x00]))  # PINGREQ
                        last_ping = time.monotonic()
                    except Exception:
                        break
                try:
                    first, body = _read_packet(self.sock)
                    ptype = first >> 4
                    if ptype == 3:  # PUBLISH
                        qos = (first >> 1) & 0x03
                        tlen = struct.unpack("!H", body[:2])[0]
                        topic = body[2 : 2 + tlen].decode("utf-8")
                        pos = 2 + tlen
                        if qos > 0:
                            pid = struct.unpack("!H", body[pos : pos + 2])[0]
                            pos += 2
                            with self._lock:
                                self.sock.sendall(bytes([0x40, 0x02]) + struct.pack("!H", pid))
                        on_message(topic, body[pos:].decode("utf-8", errors="replace"))
                except socket.timeout:
                    continue
                except Exception:
                    break

        self._thread = threading.Thread(target=run, daemon=True)
        self._thread.start()

    def disconnect(self):
        self._stop.set()
        try:
            if self.sock:
                with self._lock:
                    self.sock.sendall(bytes([0xE0, 0x00]))  # DISCONNECT
                self.sock.close()
        except Exception:
            pass


def main():
    parser = argparse.ArgumentParser(description="Standard TSL v1.0 ESP32 RID/GPS MQTT Simulator")
    parser.add_argument("--host", default="120.236.3.246")
    parser.add_argument("--port", type=int, default=51883)
    parser.add_argument("--product", default="esp32_rid_detector")
    parser.add_argument("--sn", default="10001")
    parser.add_argument("--secret", default="12345678")
    parser.add_argument("--interval", type=float, default=1.0, help="每轮上报间隔（秒）")
    parser.add_argument("--count", type=int, default=0, help="上报轮数，0 表示持续运行")
    parser.add_argument("--send-fault", action="store_true", help="首轮额外上报一条 device_fault 事件")
    args = parser.parse_args()

    pk = args.product
    dk = args.sn
    gps_interval_ms = 60000
    boot_ts = time.monotonic()

    # 标准物模型 Topic
    status_topic = f"sys/{pk}/{dk}/thing/status"
    prop_post_topic = f"sys/{pk}/{dk}/thing/property/post"
    rid_event_topic = f"sys/{pk}/{dk}/thing/event/rid_detected/post"
    fault_event_topic = f"sys/{pk}/{dk}/thing/event/device_fault/post"
    service_invoke_sub = f"sys/{pk}/{dk}/thing/service/+/invoke"

    client = StdlibMqttClient(args.host, args.port)
    rc = client.connect(
        client_id=f"{pk}:{dk}",
        username=f"{pk}&{dk}",
        password=args.secret,
        keepalive=60,
        will_topic=status_topic,
        will_payload=json.dumps({"online": False, "reason": "lwt"}),
    )
    if rc != 0:
        raise SystemExit(f"[{pk}:{dk}] MQTT connect failed, CONNACK rc={rc}")
    print(f"[{pk}:{dk}] Connected to VerneMQ ({args.host}:{args.port})")

    client.subscribe(service_invoke_sub, qos=1)

    def on_message(topic: str, payload_str: str):
        nonlocal gps_interval_ms
        try:
            req = json.loads(payload_str)
        except Exception:
            return
        req_id = req.get("req_id", "")
        service_id = req.get("service") or topic.split("/thing/service/")[1].split("/invoke")[0]
        params = req.get("params") or {}
        print(f"[{pk}:{dk}] Received service invoke on {topic}: {req}")

        resp = {"req_id": req_id, "ok": True}
        if service_id == "set_gps":
            gps_interval_ms = int(params.get("interval_ms", gps_interval_ms))
            resp["interval_ms"] = gps_interval_ms
        elif service_id == "get_info":
            resp.update({
                "sn": dk,
                "mac": "02:11:22:33:44:55",
                "firmware_version": "1.2.0",
                "ip_mode": "dhcp",
                "local_ip": "192.168.1.20",
                "local_data_port": 8888,
                "gps_interval_ms": gps_interval_ms,
                "push": {"enable": True, "host": args.host, "port": args.port, "connected": True, "tx_count": 1280},
                "cellular": {"ready": True, "imei": dk, "csq": 24},
                "persisted": True,
                "pending_apply": False,
            })
        elif service_id == "ota_notify":
            resp.update({"accepted": True, "current_version": "1.2.0"})
        elif service_id == "reboot":
            resp["reboot_in_ms"] = int(params.get("delay_ms", 500))

        reply_topic = f"sys/{pk}/{dk}/thing/service/{service_id}/reply"
        client.publish(reply_topic, resp, qos=1)
        print(f"[{pk}:{dk}] Published reply to {reply_topic}: {resp}")

    client.start_loop(on_message)

    # 1. 上线状态 & 静态/健康属性（上线时上报一次）
    client.publish(status_topic, {"online": True, "reason": "sim_boot"}, qos=1)
    client.publish(
        prop_post_topic,
        {
            "params": {
                "firmware_version": "1.2.0",
                "hardware_version": "ESP32-S3-V2",
                "gps_interval_ms": gps_interval_ms,
                "ip_mode": "dhcp",
                "local_ip": "192.168.1.20",
                "local_data_port": 8888,
                "mac_address": "02:11:22:33:44:55",
                "cellular_status": {"imei": dk, "csq": 24, "online": True},
                "hardware_health": {
                    "status": "normal",
                    "gps": "ok",
                    "cellular": "ok",
                    "wifi_sniffer": "ok",
                    "ble_sniffer": "ok",
                },
                "uptime_s": int(time.monotonic() - boot_ts),
            }
        },
        qos=1,
    )
    print(f"[{pk}:{dk}] Published online status & initial properties")

    if args.send_fault:
        client.publish(
            fault_event_topic,
            {
                "level": "ERROR",
                "params": {
                    "module": "gps",
                    "code": "GPS_ANTENNA_OPEN",
                    "message": "模拟 GPS 天线开路告警",
                },
            },
            qos=1,
        )
        print(f"[{pk}:{dk}] Published device_fault event")

    step = 0
    try:
        while args.count == 0 or step < args.count:
            now_ms = int(time.time() * 1000)
            angle = (step * 10) % 360
            rad = math.radians(angle)
            drone_lat = round(22.7364902 + 0.001 * math.sin(rad), 7)
            drone_lon = round(113.8765335 + 0.001 * math.cos(rad), 7)

            # 标准事件：rid_detected
            rid_event = {
                "level": "INFO",
                "params": {
                    "detector_sn": dk,
                    "standard": "GB 46750-2025",
                    "source_type": "wifi",
                    "channel": 6,
                    "channel_desc": "2.4GHz",
                    "capture_time_ms": int((time.monotonic() - boot_ts) * 1000),
                    "source_mac": "8C:1E:D9:3B:AE:1D",
                    "rssi_dbm": -71,
                    "protocol_version": "V1.0",
                    "serial_number": "1581F8HGX261H00A1CJ1",
                    "drone_model": "Matrice 4TD",
                    "real_name_registration": None,
                    "operation_category": "开放类",
                    "drone_class": "轻型",
                    "gcs": {
                        "type": "地面控制站",
                        "longitude": 113.8762366,
                        "latitude": 22.7441417,
                        "altitude": 49.5,
                    },
                    "drone": {
                        "longitude": drone_lon,
                        "latitude": drone_lat,
                        "track_angle": float(angle),
                        "ground_speed": 10.9,
                        "relative_altitude": 118.0,
                        "vertical_speed": 0.0,
                        "altitude": 168.0,
                        "barometric_altitude": 124.0,
                    },
                    "status": {
                        "operation_status": "空中",
                        "coordinate_system": "WGS-84",
                        "horizontal_accuracy": 12,
                        "vertical_accuracy": 2,
                        "speed_accuracy": 4,
                    },
                    "timestamp_ms": now_ms,
                    "timestamp_accuracy": 1,
                },
            }
            client.publish(rid_event_topic, rid_event, qos=0)

            # 标准属性：gps（增量上报）
            if step % 5 == 0:
                gps_prop = {
                    "params": {
                        "gps": {
                            "detector_sn": dk,
                            "lat": 22.7499338,
                            "lon": 113.8866923,
                            "alt_m": 86.0,
                            "geoid_m": -3.1,
                            "speed_kmh": 0.249,
                            "course_deg": 120.0,
                            "fixq": 1,
                            "sats": 12,
                            "hdop": 0.95,
                            "gps_utc_time_ms": now_ms,
                        }
                    }
                }
                client.publish(prop_post_topic, gps_prop, qos=1)
                print(f"[{pk}:{dk}] Published rid_detected event & gps property (step={step})")
            else:
                print(f"[{pk}:{dk}] Published rid_detected event (step={step})")

            step += 1
            if args.count == 0 or step < args.count:
                time.sleep(args.interval)
        time.sleep(0.5)
    except KeyboardInterrupt:
        pass
    finally:
        client.disconnect()
        print(f"[{pk}:{dk}] Disconnected")


if __name__ == "__main__":
    main()
