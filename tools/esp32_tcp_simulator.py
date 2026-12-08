#!/usr/bin/env python3
"""
ESP32-S3/C3 硬件本地 TCP 模拟器（零外部依赖，仅用 Python 标准库）
完全还原附件协议：
  - TCP 8888 (数据口)：客户端(边缘网关)连入后，按行推送原始 GPS JSON 与 GB 46750-2025 RID JSON
  - TCP 8889 (控制口)：接收单行 JSON 指令 (get_info / set_gps / set_sources 等)，返回单行 JSON 响应
"""

import json
import math
import socket
import threading
import time
import argparse


def main():
    parser = argparse.ArgumentParser(description="ESP32-S3/C3 Native TCP 8888/8889 Hardware Simulator")
    parser.add_argument("--sn", default="10001")
    parser.add_argument("--data-port", type=int, default=8888)
    parser.add_argument("--ctrl-port", type=int, default=8889)
    args = parser.parse_args()

    state = {"gps_interval_ms": 5000, "sources": ["rid", "gps"]}

    def handle_data_client(conn, addr):
        print(f"[8888] Edge gateway connected from {addr}")
        step = 0
        try:
            while True:
                angle = (step * 10) % 360
                rad = math.radians(angle)
                rid_msg = {
                    "SN": args.sn,
                    "rid": {
                        "standard": "GB 46750-2025",
                        "source_type": "wifi",
                        "channel": 6,
                        "channel_desc": "2.4GHz",
                        "capture_time_ms": int(time.monotonic() * 1000),
                        "source_mac": "8C:1E:D9:3B:AE:1D",
                        "rssi_dbm": -71,
                        "protocol_version": "V1.0",
                        "serial_number": "1581F8HGX261H00A1CJ1",
                        "drone_model": "Matrice 4TD",
                        "real_name_registration": None,
                        "operation_category": "开放类",
                        "drone_class": "轻型",
                        "gcs": {"type": "地面控制站", "longitude": 113.8762366, "latitude": 22.7441417, "altitude": 49.5},
                        "drone": {
                            "longitude": round(113.8765335 + 0.001 * math.cos(rad), 7),
                            "latitude": round(22.7364902 + 0.001 * math.sin(rad), 7),
                            "track_angle": float(angle),
                            "ground_speed": 10.9,
                            "relative_altitude": 118.0,
                            "vertical_speed": 0.0,
                            "altitude": 168.0,
                            "barometric_altitude": 124.0
                        },
                        "status": {
                            "operation_status": "空中",
                            "coordinate_system": "WGS-84",
                            "horizontal_accuracy": 12,
                            "vertical_accuracy": 2,
                            "speed_accuracy": 4
                        },
                        "timestamp_ms": int(time.time() * 1000),
                        "timestamp_accuracy": 1
                    }
                }
                conn.sendall((json.dumps(rid_msg, ensure_ascii=False) + "\n").encode("utf-8"))

                if step % 5 == 0:
                    now_utc = time.gmtime()
                    gps_msg = {
                        "SN": args.sn,
                        "gps": {
                            "time": time.strftime("%H%M%S.00", now_utc),
                            "date": time.strftime("%Y-%m-%d", now_utc),
                            "lat": 22.7499338,
                            "lon": 113.8866923,
                            "alt_m": 86.0,
                            "geoid_m": -3.1,
                            "speed_kmh": 0.249,
                            "course_deg": 120.0,
                            "fixq": 1,
                            "sats": 12,
                            "hdop": 0.95
                        }
                    }
                    conn.sendall((json.dumps(gps_msg) + "\n").encode("utf-8"))
                step += 1
                time.sleep(1)
        except Exception as e:
            print(f"[8888] Client {addr} disconnected: {e}")
        finally:
            conn.close()

    def handle_ctrl_client(conn, addr):
        try:
            line = conn.recv(1024).decode("utf-8").strip()
            if not line:
                return
            req = json.loads(line)
            cmd = req.get("cmd")
            print(f"[8889] Received cmd from {addr}: {req}")
            resp = {"ok": True, "cmd": cmd}
            if cmd == "set_gps":
                state["gps_interval_ms"] = int(req.get("interval_ms", state["gps_interval_ms"]))
                resp["interval_ms"] = state["gps_interval_ms"]
            elif cmd == "set_sources":
                state["sources"] = req.get("sources", state["sources"])
                resp["sources"] = state["sources"]
            elif cmd == "get_info":
                resp.update({
                    "SN": args.sn,
                    "mac": "02:11:22:33:44:55",
                    "ip": "192.168.1.20",
                    "data_port": args.data_port,
                    "gps_interval_ms": state["gps_interval_ms"],
                    "sources": state["sources"]
                })
            conn.sendall((json.dumps(resp) + "\n").encode("utf-8"))
        except Exception as e:
            conn.sendall((json.dumps({"ok": False, "err": str(e)}) + "\n").encode("utf-8"))
        finally:
            conn.close()

    def serve(port, handler):
        srv = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        srv.bind(("0.0.0.0", port))
        srv.listen(5)
        print(f"ESP32 Simulator [{args.sn}] listening on TCP :{port}")
        while True:
            conn, addr = srv.accept()
            threading.Thread(target=handler, args=(conn, addr), daemon=True).start()

    threading.Thread(target=serve, args=(args.data_port, handle_data_client), daemon=True).start()
    serve(args.ctrl_port, handle_ctrl_client)


if __name__ == "__main__":
    main()
