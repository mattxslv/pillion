"""Serves phonejs/ for the browser phone simulator (sim.html) and for hot-reloading the iPhone app.

Also answers /resolve?url=... with the final URL after redirects, standing in for the phone's
NavHost.resolve (browsers can't follow cross-site redirects like maps.app.goo.gl themselves).

  python -I tools/phonejs/serve.py [port] [--lan]
"""
import http.server
import os
import sys
import urllib.parse
import urllib.request

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "phonejs")


class Handler(http.server.SimpleHTTPRequestHandler):
    def __init__(self, *a, **kw):
        super().__init__(*a, directory=ROOT, **kw)

    def do_GET(self):
        u = urllib.parse.urlparse(self.path)
        if u.path != "/resolve":
            return super().do_GET()
        target = urllib.parse.parse_qs(u.query).get("url", [""])[0]
        final = ""
        if target.startswith(("http://", "https://")):
            try:
                req = urllib.request.Request(target, headers={"User-Agent": "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X)"})
                with urllib.request.urlopen(req, timeout=15) as r:
                    final = r.geturl()
            except Exception as e:  # noqa: BLE001 - report as empty result
                self.log_message("resolve failed: %s", e)
        body = final.encode("utf-8")
        self.send_response(200)
        self.send_header("Content-Type", "text/plain; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)


if __name__ == "__main__":
    port = int(sys.argv[1]) if len(sys.argv) > 1 and sys.argv[1].isdigit() else 8765
    host = "0.0.0.0" if "--lan" in sys.argv else "127.0.0.1"
    print(f"serving {os.path.abspath(ROOT)} on http://{host}:{port}/  (simulator: /sim.html)")
    http.server.ThreadingHTTPServer((host, port), Handler).serve_forever()
