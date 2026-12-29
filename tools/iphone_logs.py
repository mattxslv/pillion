"""Copy Waypoint's ride logs off an iPhone plugged into this PC (USB), no sharing needed.

The app writes Documents/Logs (waypoint-YYYY-MM-DD.log + a dash picture every 5 s) and Documents/BugReports;
it has UIFileSharingEnabled, so the folder is readable over USB (house_arrest), like Finder / iTunes file sharing.

Usage:  python tools/iphone_logs.py [output dir]      (needs: pip install pymobiledevice3; iPhone unlocked,
        "Trust this computer" accepted once; Windows: Apple Mobile Device Support / Apple Devices installed)
"""
import asyncio
import os
import sys

from pymobiledevice3.lockdown import create_using_usbmux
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


async def main():
    out = sys.argv[1] if len(sys.argv) > 1 else os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "phone-logs")
    lockdown = await create_using_usbmux()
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
