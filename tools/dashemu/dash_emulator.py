"""Headless NMAX dash emulator (NaviLite over TCP) for testing the real iOS app without the bike.

The app's DEBUG build connects to 127.0.0.1:7220 when no bike accessory is present (TCPConn), so in the
iOS Simulator it talks to this script exactly like it would to the NMAX over Bluetooth:

  ESN (66) -> [phone: ESN ACK 81, AUTH 33] -> SEC_DATA (83, part number + nonce, XOR 0x0a)
  -> [phone: SEC_DATA ACK 84 = nonce] -> setup burst -> IMAGE (0) frames, each answered with IMAGE ACK (80)

It also presses "handlebar switches" on a schedule (dash -> phone requests, e.g. 51 zoom in), checks every
JPEG is 480x234, saves a frame every --every seconds and writes report.json with the numbers a test needs:
frames, ACK'd frames, fps, the longest gap between frames (a freeze shows up here), services seen.

  python -I tools/dashemu/dash_emulator.py --out e2e --duration 150 \
      --script "10:51,12:52,14:51,14.2:51,20:52,20.2:52,24:99"

Times in --script are seconds after authentication; repeat a code for double presses.
Data formats follow the Pillion protocol notes (docs/PROTOCOL.md) and navcore's SimDash.

Desk testing with the real iPhone (run-fake-dash.cmd):
  python -I tools/dashemu/dash_emulator.py --lan --web 8766
then in the app: NAV TEST > "Test dash on PC" = this PC's IP; open http://localhost:8766 for the live
480x234 dash screen, fps/gap stats and handlebar-switch buttons.
"""
import argparse
import http.server
import json
import os
import random
import socket
import struct
import threading
import time

MAGIC = b"nAl@"
FT_MCU = 5
PART = "006-B3952-00"           # NMAX/XMAX CCU family -> 480x234 viewport
W, H = 480, 234

# Live view for --web: latest frame, current session, recent frame times, event log.
LIVE = {"jpeg": None, "session": None, "times": [], "sizes": [], "log": []}
# What the real dash draws on top of the picture (from its UI source, gillwei7/XMAX_RT1172 Navigation.c):
# road bar text (svc 3), "navigating" (svc 2) -> blue arrival box + ETA (svc 1), +/- buttons hidden while the
# frame's image type is 1 (junction view), zoom switches only after a zoom-level frame (svc 14).
OV_DEFAULT = {"road": "Road", "nav": 0, "eta": 0, "imgType": 3, "armed": False}
LIVE["ov"] = dict(OV_DEFAULT)
LIVE_LOCK = threading.Lock()


def live_log(msg):
    with LIVE_LOCK:
        LIVE["log"].append(time.strftime("%H:%M:%S ") + msg)
        del LIVE["log"][:-40]


def crc32_mpeg2(data: bytes) -> int:
    c = 0xFFFFFFFF
    for b in data:
        c ^= b << 24
        for _ in range(8):
            c = ((c << 1) ^ 0x04C11DB7) if c & 0x80000000 else (c << 1)
            c &= 0xFFFFFFFF
    return c


def frame(svc: int, pdt: int, payload: bytes, ft: int = FT_MCU) -> bytes:
    h = MAGIC + bytes([1, ft, svc]) + struct.pack("<I", len(payload)) + bytes([pdt])
    return h + struct.pack("<I", crc32_mpeg2(h + payload)) + payload


def jpeg_size(j: bytes):
    i = 2
    while i + 9 < len(j):
        if j[i] != 0xFF:
            return None
        m = j[i + 1]
        if m in (0xC0, 0xC1, 0xC2):
            hgt, wid = struct.unpack(">HH", j[i + 5:i + 9])
            return wid, hgt
        i += 2 + struct.unpack(">H", j[i + 2:i + 4])[0]
    return None


class Session:
    def __init__(self, sock, args, report):
        self.s, self.a, self.r = sock, args, report
        self.buf = b""
        self.lock = threading.Lock()
        self.state = "esn"
        self.nonce = bytes(random.randrange(256) for _ in range(4))
        self.got81 = self.got33 = False
        self.auth_t = None
        self.last_frame_t = None
        self.last_save = 0.0

    def send(self, b):
        with self.lock:
            self.s.sendall(b)

    def stalling(self, now):
        st = self.r.get("stall")
        return st is not None and st["start"] is not None and st["start"] <= now < st["start"] + st["len"]

    def run(self):
        self.s.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
        st = self.r.get("stall")
        now = time.time() - T0
        if st is not None and st["start"] is not None and st["start"] <= now < st["start"] + st["len"] + 30:
            # Like the bike (ride logs 2026-12-29/30): a link reopened during / just after a stall gets no hello.
            st["reconnects"] += 1
            self.r["events"].append([round(now, 2), "phone reconnected during the stall: no hello (like the bike)"])
        else:
            self.send(frame(66, 1, b"TESTESN0001"))
            self.r["events"].append([round(time.time() - T0, 2), "connected, sent ESN"])
        live_log("phone connected")
        with LIVE_LOCK:
            LIVE["session"] = self
        LIVE["ov"] = dict(OV_DEFAULT)
        threading.Thread(target=self.buttons, daemon=True).start()
        self.s.settimeout(1.0)
        last_rx = time.time()
        while time.time() - T0 < self.a.duration:
            try:
                d = self.s.recv(65536)
            except socket.timeout:
                # Desk testing: a phone that walked off Wi-Fi never closes its connection; drop it after 8 s of
                # silence so the next connection is served.
                if self.a.web and time.time() - last_rx > 8:
                    live_log("phone silent for 8 s - dropping the connection")
                    break
                continue
            except OSError:
                break
            last_rx = time.time()
            if not d:
                break
            self.buf += d
            self.parse()
        self.r["events"].append([round(time.time() - T0, 2), "session ended"])
        live_log("phone disconnected")
        with LIVE_LOCK:
            if LIVE["session"] is self:
                LIVE["session"] = None

    def parse(self):
        while True:
            i = self.buf.find(MAGIC)
            if i < 0 or len(self.buf) - i < 16:
                return
            if i:
                self.buf = self.buf[i:]
            size = struct.unpack("<I", self.buf[7:11])[0]
            if len(self.buf) < 16 + size:
                return
            hdr, crc, pl = self.buf[:12], struct.unpack("<I", self.buf[12:16])[0], self.buf[16:16 + size]
            self.buf = self.buf[16 + size:]
            if crc32_mpeg2(hdr + pl) != crc:
                self.r["crc_errors"] += 1
                continue
            self.handle(hdr[6], pl)

    def handle(self, svc, pl):
        now = time.time() - T0
        seen = self.r["services_seen"]
        seen[str(svc)] = seen.get(str(svc), 0) + 1
        if svc == 81:
            self.got81 = True
        elif svc == 33:
            self.got33 = True
        elif svc == 84:
            ok = pl == self.nonce
            self.r["auth_ok"] = ok
            self.state = "authed" if ok else "auth_failed"
            self.auth_t = now
            st = self.r.get("stall")
            if ok and st is not None and st["start"] is None:
                st["start"] = round(now + st["at"], 2)
                threading.Thread(target=self.stall_speed, daemon=True).start()
            self.r["events"].append([round(now, 2), "authenticated" if ok else "AUTH FAILED"])
            live_log("login OK" if ok else "LOGIN FAILED")
        elif svc == 2 and pl:
            with LIVE_LOCK:
                LIVE["ov"]["nav"] = pl[0]
        elif svc == 1 and len(pl) >= 4:
            with LIVE_LOCK:
                LIVE["ov"]["eta"] = struct.unpack("<I", pl[:4])[0]
        elif svc == 14:
            with LIVE_LOCK:
                LIVE["ov"]["armed"] = True
        if svc == 3:
            with LIVE_LOCK:
                LIVE["ov"]["road"] = pl.decode("utf-8", "replace") if pl else "Road"
                # Dash UI source (Navigation.ewu, NaviCurrentRoad.SetItemBounds): a text wider than the bar
                # (436 px, 24 pt font) switches it to left alignment + ellipsis, and nothing switches it back.
                # ~13 px per character at 24 pt (30 x "W" is far over).
                if len(LIVE["ov"]["road"]) * 13 > 436 or LIVE["ov"]["road"].count("W") >= 20:
                    LIVE["ov"]["left"] = True
        if svc == 3 and pl:
            road = pl.decode("utf-8", "replace")
            if road not in self.r["road_names"]:
                self.r["road_names"].append(road)
                live_log(f"road-name strip (svc 3): {road}")
        elif svc == 0:
            self.image(pl, now)
        if self.state == "esn" and self.got81 and self.got33:
            plain = PART.encode() + self.nonce
            self.send(frame(83, 1, bytes(b ^ 0x0A for b in plain)))
            self.state = "await_auth"

    def image(self, pl, now):
        if self.state != "authed" or len(pl) < 4:
            self.r["rejected_frames"] += 1
            return
        jpeg = pl[3:]
        dims = jpeg_size(jpeg)
        if dims != (W, H):
            self.r["bad_size_frames"] += 1
            self.r["events"].append([round(now, 2), f"BAD IMAGE SIZE {dims} (dash would show Connection Error)"])
        self.r["frames"] += 1
        self.r["bytes"] += len(jpeg)
        if self.last_frame_t is not None:
            gap = now - self.last_frame_t
            # Pictures closer than 110 ms (faster than ~9 fps): the real dash flickers then (bike, 2026-12-22).
            if gap < 0.110:
                self.r["short_gaps"] = self.r.get("short_gaps", 0) + 1
            self.r["min_gap_s"] = round(min(self.r.get("min_gap_s", 99.0), gap), 3)
            if gap > self.r["longest_gap_s"]:
                self.r["longest_gap_s"] = round(gap, 2)
                self.r["longest_gap_at_s"] = round(now, 1)
        if self.r["first_frame_s"] is None:
            self.r["first_frame_s"] = round(now, 2)
        if self.last_frame_t is not None and now - self.last_frame_t > 2.0:
            live_log(f"FREEZE: {now - self.last_frame_t:.1f} s without a frame")
        self.last_frame_t = now
        with LIVE_LOCK:
            LIVE["ov"]["imgType"] = pl[0]
            LIVE["jpeg"] = jpeg
            LIVE["times"].append(time.time())
            LIVE["sizes"].append(len(jpeg))
            del LIVE["times"][:-100]
            del LIVE["sizes"][:-100]
        if self.stalling(now):
            # Stall (--stall): the dash stops answering pictures but keeps sending its speed (svc 65).
            self.r["stall"]["unacked"] += 1
            return
        st = self.r.get("stall")
        if st is not None and st["start"] is not None and now >= st["start"] + st["len"] and st["acked_after"] is None:
            st["acked_after"] = round(now, 2)
            self.r["events"].append([round(now, 2), "stall over: picture answered again"])
        if self.a.web:                          # desk testing: live view only, no frame files
            self.ack()
            return
        if now - self.last_save >= self.a.every:
            self.last_save = now
            name = f"f{int(now * 10):05d}.jpg"
            with open(os.path.join(self.a.out, "frames", name), "wb") as f:
                f.write(jpeg)
            self.r["saved"].append(name)
        self.ack()

    def ack(self):
        time.sleep(0.055)                       # dash JPEG decode time
        self.send(frame(80, 0, b"\x01"))
        self.r["acks"] += 1

    def stall_speed(self):
        st = self.r["stall"]
        while time.time() - T0 < st["start"]:
            time.sleep(0.05)
        self.r["events"].append([round(time.time() - T0, 2), f"stall: no picture answers for {st['len']} s, speed frames go on"])
        while self.stalling(time.time() - T0):
            try:
                self.send(frame(65, 0, b"\x00\x00\x00"))
            except OSError:
                return
            time.sleep(1.0)

    def buttons(self):
        """Press the scripted 'handlebar switches' (dash -> phone requests) after authentication."""
        while self.auth_t is None and time.time() - T0 < self.a.duration:
            time.sleep(0.05)
        if self.auth_t is None:
            return
        for at, code in self.a.plan:
            wait = self.auth_t + at - (time.time() - T0)
            if wait > 0:
                time.sleep(wait)
            try:
                self.send(frame(code, 0, b""))
                self.r["buttons_sent"].append([round(time.time() - T0, 2), code])
            except OSError:
                return


def lan_ips():
    """This PC's Wi-Fi/LAN IPv4 addresses (what to type into the app)."""
    ips = set()
    try:
        u = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        u.connect(("10.255.255.255", 1))        # no packet is sent; just picks the outgoing interface
        ips.add(u.getsockname()[0])
        u.close()
    except OSError:
        pass
    try:
        for info in socket.getaddrinfo(socket.gethostname(), None, socket.AF_INET):
            ips.add(info[4][0])
    except OSError:
        pass
    return sorted(i for i in ips if not i.startswith("127."))


class Web(http.server.BaseHTTPRequestHandler):
    """Live view for desk testing: the dash screen, stats and handlebar-switch buttons."""
    report = None
    page = b""
    ips = ""

    def log_message(self, *a):
        pass

    def reply(self, code, body, ctype):
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        path, _, q = self.path.partition("?")
        if path == "/":
            # Read on every request, so edits to the page show on a browser refresh (no emulator restart).
            try:
                with open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "fake_dash.html"), "rb") as f:
                    return self.reply(200, f.read(), "text/html; charset=utf-8")
            except OSError:
                return self.reply(200, self.page, "text/html; charset=utf-8")
        if path == "/frame.jpg":
            with LIVE_LOCK:
                j = LIVE["jpeg"]
            return self.reply(200, j, "image/jpeg") if j else self.reply(204, b"", "text/plain")
        if path == "/stats":
            r = self.report
            with LIVE_LOCK:
                t, sz, sess, log = list(LIVE["times"]), list(LIVE["sizes"]), LIVE["session"], list(LIVE["log"])
                ov = dict(LIVE["ov"])
            now = time.time()
            recent = [x for x in t if now - x < 5]
            last = sz[-20:]
            st = {"connected": sess is not None, "authed": bool(sess and sess.state == "authed"),
                  "fps": round(len(recent) / 5, 1), "kb": round(sum(last) / max(1, len(last)) / 1024, 1),
                  "frames": r["frames"], "gap": r["longest_gap_s"], "age": round(now - t[-1], 1) if t else "-",
                  "log": log, "ips": self.ips, "ov": ov}
            return self.reply(200, json.dumps(st).encode(), "application/json")
        if path == "/press":
            args = dict(kv.split("=", 1) for kv in q.split("&") if "=" in kv)
            svc, n = int(args.get("svc", 0)), int(args.get("n", 1))
            with LIVE_LOCK:
                sess = LIVE["session"]
            if not sess or sess.state != "authed":
                return self.reply(409, b"no phone", "text/plain")
            if svc in (51, 52) and n == 1:
                # Like the real dash: zoom switches do nothing while its +/- buttons are hidden (image type 1),
                # and each press needs a fresh zoom-level frame (svc 14) from the phone.
                with LIVE_LOCK:
                    ov = LIVE["ov"]
                    why = "buttons hidden" if ov["imgType"] == 1 else ("not armed (no svc 14)" if not ov["armed"] else "")
                    if not why:
                        ov["armed"] = False
                if why:
                    live_log(f"switch svc {svc} IGNORED by dash: {why}")
                    return self.reply(200, b"ignored", "text/plain")

            def go():
                for _ in range(n):
                    try:
                        sess.send(frame(svc, 0, b""))
                    except OSError:
                        return
                    time.sleep(0.2)
            threading.Thread(target=go, daemon=True).start()
            live_log(f"switch pressed: svc {svc}" + (" x2 (double)" if n > 1 else ""))
            return self.reply(200, b"ok", "text/plain")
        self.reply(404, b"", "text/plain")


def main():
    global T0
    ap = argparse.ArgumentParser()
    ap.add_argument("--port", type=int, default=7220)
    ap.add_argument("--out", default="e2e")
    ap.add_argument("--duration", type=float, default=150)
    ap.add_argument("--every", type=float, default=3.0, help="save a frame every N seconds")
    ap.add_argument("--script", default="", help="comma list of <seconds after auth>:<service id>")
    ap.add_argument("--lan", action="store_true", help="accept the phone over Wi-Fi (bind 0.0.0.0, not 127.0.0.1)")
    ap.add_argument("--web", type=int, default=0, help="serve the live dash screen + switch buttons on this port")
    ap.add_argument("--stall", default="", help="<seconds after auth>:<length>: stop answering pictures (keep sending"
                    " speed) like the bike did; a link reopened then gets no hello")
    a = ap.parse_args()
    if a.web and a.duration == 150:
        a.duration = 10 ** 9                    # desk testing: run until the window is closed
    a.plan = sorted((float(t), int(c)) for t, c in (x.split(":") for x in a.script.split(",") if x))
    os.makedirs(os.path.join(a.out, "frames"), exist_ok=True)
    report = {"auth_ok": False, "frames": 0, "acks": 0, "bytes": 0, "first_frame_s": None, "longest_gap_s": 0.0,
              "longest_gap_at_s": None, "rejected_frames": 0, "bad_size_frames": 0, "crc_errors": 0,
              "services_seen": {}, "road_names": [], "buttons_sent": [], "saved": [], "events": [], "sessions": 0}
    if a.stall:
        at, ln = (float(x) for x in a.stall.split(":"))
        report["stall"] = {"at": at, "len": ln, "start": None, "unacked": 0, "acked_after": None, "reconnects": 0}
    T0 = time.time()
    srv = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    host = "0.0.0.0" if a.lan else "127.0.0.1"
    srv.bind((host, a.port))
    srv.listen(1)
    srv.settimeout(1.0)
    if a.web:
        Web.report = report
        Web.ips = ", ".join(lan_ips()) or "see ipconfig"
        with open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "fake_dash.html"), "rb") as f:
            Web.page = f.read()
        ws = http.server.ThreadingHTTPServer(("127.0.0.1", a.web), Web)
        threading.Thread(target=ws.serve_forever, daemon=True).start()
        print(f"\n  Fake NMAX dash is running.\n  In the app (NAV TEST > Test dash on PC) enter: {Web.ips}"
              f"\n  Live dash screen: http://localhost:{a.web}\n  Close this window to stop.\n", flush=True)
    else:
        print(f"dash emulator on {host}:{a.port} for {a.duration:.0f}s", flush=True)
    while time.time() - T0 < a.duration:
        try:
            c, _ = srv.accept()
        except socket.timeout:
            continue
        report["sessions"] += 1
        if a.web:
            # Desk testing: a new connection replaces the old one (the phone reconnected).
            with LIVE_LOCK:
                old = LIVE["session"]
            if old is not None:
                try:
                    old.s.close()
                except OSError:
                    pass

            def serve(c=c):
                try:
                    Session(c, a, report).run()
                except OSError as e:
                    report["events"].append([round(time.time() - T0, 2), f"socket error {e}"])
                finally:
                    c.close()
            threading.Thread(target=serve, daemon=True).start()
            continue
        try:
            Session(c, a, report).run()
        except OSError as e:
            report["events"].append([round(time.time() - T0, 2), f"socket error {e}"])
        finally:
            c.close()
    span = (report["frames"] and (time.time() - T0 - (report["first_frame_s"] or 0))) or 1
    report["fps"] = round(report["frames"] / span, 2)
    report["t0_clock"] = time.strftime("%H:%M:%S", time.localtime(T0))   # same clock as emulator.txt
    report["avg_frame_kb"] = round(report["bytes"] / max(1, report["frames"]) / 1024, 1)
    with open(os.path.join(a.out, "report.json"), "w") as f:
        json.dump(report, f, indent=2)
    with open(os.path.join(a.out, "frames.html"), "w") as f:
        f.write("<body style='background:#111;color:#ccc;font:13px monospace'>")
        f.write(f"<pre>{json.dumps({k: v for k, v in report.items() if k not in ('saved', 'events')}, indent=1)}</pre>")
        for n in report["saved"]:
            f.write(f"<div><img src='frames/{n}' width=480><br>{int(n[1:6]) / 10:.1f}s</div>")
    print(json.dumps({k: report[k] for k in ("auth_ok", "frames", "acks", "fps", "longest_gap_s", "avg_frame_kb")}), flush=True)


T0 = 0.0
if __name__ == "__main__":
    main()
