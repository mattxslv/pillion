"""Copy Waypoint's ride logs off an iPhone plugged into this PC (USB), no sharing needed.

The app writes Documents/Logs (waypoint-YYYY-MM-DD.log + a dash picture every 5 s) and Documents/BugReports;
it has UIFileSharingEnabled, so the folder is readable over USB (house_arrest), like Finder / iTunes file sharing.

Usage:  python tools/iphone_logs.py [output dir]      (needs: pip install pymobiledevice3; iPhone unlocked,
        "Trust this computer" accepted once; Windows: Apple Mobile Device Support / Apple Devices installed)
        Without the cable it finds the phone on the same Wi-Fi, after `python -m pymobiledevice3 lockdown
        wifi-connections on` was run once with the phone plugged in.
"""
import asyncio
import glob
import inspect
import ipaddress
import os
import plistlib
import sys

from pymobiledevice3.lockdown import create_using_tcp, create_using_usbmux
from pymobiledevice3.services.house_arrest import HouseArrestService
from pymobiledevice3.services.installation_proxy import InstallationProxyService

NAMES = ("waypoint", "pillion")


async def find_app(lockdown):
    apps = await InstallationProxyService(lockdown=lockdown).get_apps(application_type="User")
    hits = []
    for bid, info in apps.items():
        label = " ".join(str(info.get(k, "")) for k in ("CFBundleDisplayName", "CFBundleName", "CFBundleExecutable"))
        if any(n in label.lower() or n in bid.lower() for n in NAMES):
            hits.append((bid, label.strip()))
    return hits


async def pull_tree(afc, remote, local):
    n = 0
    if not await afc.exists(remote):
        return 0
    os.makedirs(local, exist_ok=True)
    for name in await afc.listdir(remote):
        r, l = remote + "/" + name, os.path.join(local, name)
        if await afc.isdir(r):
            n += await pull_tree(afc, r, l)
        else:
            st = await afc.stat(r)
            size = int(st.get("st_size", -1))
            if os.path.exists(l) and os.path.getsize(l) == size and not name.endswith(".log"):
                continue  # pictures / reports already copied
            with open(l, "wb") as f:
                f.write(await afc.get_file_contents(r))
            n += 1
    return n


# Pair records written when the phone was trusted over USB (Windows: Apple Mobile Device Support; macOS / Linux: usbmuxd).
PAIR_DIRS = ["C:/ProgramData/Apple/Lockdown", "/var/db/lockdown", "/var/lib/lockdown"]


async def wifi_lockdown():
    """No phone on USB: find it on the Wi-Fi (Bonjour _apple-mobdev2, needs "wifi-connections on" set once over USB)
    and connect with the pair record from the USB trust (Apple's PC service doesn't list Wi-Fi phones here)."""
    from pymobiledevice3.bonjour import browse_mobdev2
    found = browse_mobdev2(timeout=5)
    if inspect.isawaitable(found):
        found = await found
    records = [f for d in PAIR_DIRS for f in glob.glob(os.path.join(d, "*.plist")) if "-" in os.path.basename(f)]
    for svc in found:
        ips = [a.ip for a in svc.addresses if ipaddress.ip_address(a.ip.split("%")[0]).version == 4] +               [a.ip for a in svc.addresses if ipaddress.ip_address(a.ip.split("%")[0]).version == 6]
        for ip in ips:
            for rec_file in records:
                try:
                    with open(rec_file, "rb") as fh:
                        rec = plistlib.load(fh)
                    udid = os.path.splitext(os.path.basename(rec_file))[0]
                    ld = create_using_tcp(hostname=ip, identifier=udid, pair_record=rec, autopair=False)
                    if inspect.isawaitable(ld):
                        ld = await ld
                    print(f"over Wi-Fi ({ip})")
                    return ld
                except Exception:
                    continue
    return None


async def main():
    out = sys.argv[1] if len(sys.argv) > 1 else os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "phone-logs")
    try:
        lockdown = await create_using_usbmux()
    except Exception:
        lockdown = await wifi_lockdown()
        if lockdown is None:
            sys.exit("iPhone not found on USB or Wi-Fi (Wi-Fi: same network, phone awake; turned on once over USB with "
                     "`python -m pymobiledevice3 lockdown wifi-connections on`)")
    print(f"iPhone: {lockdown.display_name} ({lockdown.product_version})")
    hits = await find_app(lockdown)
    if not hits:
        sys.exit("Waypoint not found on the phone")
    bid, label = hits[0]
    print(f"app: {label} [{bid}]")
    afc = await HouseArrestService.create(lockdown, bid, documents_only=True)
    total = 0
    for sub in ("Logs", "BugReports"):
        total += await pull_tree(afc, "/Documents/" + sub, os.path.join(out, sub))
    print(f"copied {total} file(s) to {os.path.abspath(out)}")


if __name__ == "__main__":
    asyncio.run(main())
