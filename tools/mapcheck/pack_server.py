"""Serves a downloaded offline map pack (manifest.json, index.txt, part*.bin from the `mapdata` branch) to
phonejs/compare.html?pack=1, so the map check draws exactly what the phone draws offline.

  python -I tools/mapcheck/pack_server.py <pack_dir> [port=8767]

GET /size?file=manifest.json            -> byte size (or -1)
GET /read?file=part0.bin&off=..&len=..&inflate=1 -> the bytes as text (raw-deflate cells unpacked)
"""
import http.server
import os
import sys
import urllib.parse
import zlib

DIR = sys.argv[1]
PORT = int(sys.argv[2]) if len(sys.argv) > 2 else 8767


class H(http.server.BaseHTTPRequestHandler):
    def log_message(self, *a):
        pass

    def do_GET(self):
        u = urllib.parse.urlparse(self.path)
        q = {k: v[0] for k, v in urllib.parse.parse_qs(u.query).items()}
        name = os.path.basename(q.get("file", ""))
        path = os.path.join(DIR, name)
        if u.path == "/size":
            body = str(os.path.getsize(path) if name and os.path.exists(path) else -1).encode()
        elif u.path == "/read" and os.path.exists(path):
            off, ln = int(float(q.get("off", 0))), int(float(q.get("len", 0)))
            with open(path, "rb") as f:
                f.seek(off)
                data = f.read(ln)
            if q.get("inflate") == "1":
                data = zlib.decompress(data, -15)
            body = data
        else:
            self.send_response(404); self.end_headers(); return
        self.send_response(200)
        self.send_header("Content-Type", "text/plain; charset=utf-8")
        self.send_header("Access-Control-Allow-Origin", "*")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)


print(f"pack server: {os.path.abspath(DIR)} on http://127.0.0.1:{PORT}/")
http.server.ThreadingHTTPServer(("127.0.0.1", PORT), H).serve_forever()
