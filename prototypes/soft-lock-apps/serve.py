#!/usr/bin/env python3
"""Serves the soft-lock prototype APK over the tailnet and stores reports the app sends.

    python3 -I serve.py --bind <this machine's tailnet IP> --port 8781

GET  /                      download page
GET  /kemanda-softlock.apk  the APK
POST /report                JSON report from the app, saved under ~/.cache/kemanda/softlock-reports/

Bind to the tailnet IP only. Reports list the phone's apps, so they stay on this machine.
"""
import argparse
import datetime
import html
import json
import os
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

CACHE = os.path.expanduser("~/.cache/kemanda")
APK = os.path.join(CACHE, "out", "kemanda-softlock.apk")
REPORTS = os.path.join(CACHE, "softlock-reports")


class Handler(BaseHTTPRequestHandler):
    def _send(self, code, body, ctype="text/html; charset=utf-8"):
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        if self.path in ("/", "/index.html"):
            built = "not built yet"
            if os.path.exists(APK):
                t = datetime.datetime.fromtimestamp(os.path.getmtime(APK))
                built = f"built {t:%Y-%m-%d %H:%M}, {os.path.getsize(APK) / 1e3:.0f} KB"
            page = (
                "<!doctype html><meta name=viewport content='width=device-width'>"
                "<h2>Kemanda soft lock prototype</h2>"
                f"<p><a href='/kemanda-softlock.apk'>Download APK</a> ({html.escape(built)})</p>"
            )
            return self._send(200, page.encode())
        if self.path.split("?")[0] == "/kemanda-softlock.apk" and os.path.exists(APK):
            with open(APK, "rb") as f:
                data = f.read()
            self.send_response(200)
            self.send_header("Content-Type", "application/vnd.android.package-archive")
            self.send_header("Content-Disposition", "attachment; filename=kemanda-softlock.apk")
            self.send_header("Content-Length", str(len(data)))
            self.send_header("Cache-Control", "no-store")
            self.end_headers()
            self.wfile.write(data)
            return
        self._send(404, b"not found")

    def do_POST(self):
        if self.path != "/report":
            return self._send(404, b"not found")
        n = int(self.headers.get("Content-Length", "0"))
        if n <= 0 or n > 20_000_000:
            return self._send(400, b"bad length")
        body = self.rfile.read(n)
        try:
            json.loads(body)
        except ValueError:
            return self._send(400, b"not json")
        os.makedirs(REPORTS, exist_ok=True)
        name = datetime.datetime.now().strftime("%Y%m%d-%H%M%S-%f") + ".json"
        with open(os.path.join(REPORTS, name), "wb") as f:
            f.write(body)
        self._send(200, b"ok", "text/plain")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--bind", required=True)
    ap.add_argument("--port", type=int, default=8781)
    a = ap.parse_args()
    ThreadingHTTPServer((a.bind, a.port), Handler).serve_forever()


if __name__ == "__main__":
    main()
