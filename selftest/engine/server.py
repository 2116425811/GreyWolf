import hashlib
import http.server
import os
import re
import sys
import threading
import time

ROOT = sys.argv[1]
PORT = int(sys.argv[2])
MODE = sys.argv[3] if len(sys.argv) > 3 else "range"  # range | ignore
LOG = os.path.join(ROOT, "requests.log")


class Handler(http.server.BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, *args):
        pass

    def _log(self, line):
        with open(LOG, "a") as f:
            f.write(line + "\n")

    def do_GET(self):
        path = self.path.split("?")[0].lstrip("/")
        full = os.path.join(ROOT, path)
        if not os.path.isfile(full):
            self.send_error(404)
            return
        size = os.path.getsize(full)
        rng = self.headers.get("Range")
        self._log(f"GET {path} range={rng}")

        if MODE == "range" and rng:
            m = re.match(r"bytes=(\d+)-(\d*)", rng)
            start = int(m.group(1))
            end = int(m.group(2)) if m.group(2) else size - 1
            if start >= size:
                self.send_response(416)
                self.send_header("Content-Range", f"bytes */{size}")
                self.send_header("Content-Length", "0")
                self.end_headers()
                return
            end = min(end, size - 1)
            length = end - start + 1
            self.send_response(206)
            self.send_header("Content-Range", f"bytes {start}-{end}/{size}")
            self.send_header("Content-Length", str(length))
            self.send_header("Accept-Ranges", "bytes")
            self.end_headers()
            with open(full, "rb") as f:
                f.seek(start)
                remaining = length
                while remaining > 0:
                    chunk = f.read(min(65536, remaining))
                    if not chunk:
                        break
                    self.wfile.write(chunk)
                    remaining -= len(chunk)
                    time.sleep(0.02)
            return

        # 完整返回（200），或 range 模式下的无 Range 请求
        self.send_response(200)
        self.send_header("Content-Length", str(size))
        self.end_headers()
        with open(full, "rb") as f:
            while True:
                chunk = f.read(65536)
                if not chunk:
                    break
                self.wfile.write(chunk)
                time.sleep(0.02)


if __name__ == "__main__":
    srv = http.server.ThreadingHTTPServer(("127.0.0.1", PORT), Handler)
    srv.serve_forever()
