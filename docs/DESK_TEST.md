# Desk testing with the real iPhone (fake dash on the PC)

The PC pretends to be the NMAX dash. The phone connects over Wi-Fi instead of Bluetooth and sends exactly the
pictures it would send to the bike, so you can test the real app, real GPS, the locked phone and sharing at your desk.

1. Double-click `run-fake-dash.cmd`. It prints this PC's address (for example `192.168.1.5`) and opens
   http://localhost:8766. If Windows Firewall asks, allow Python on **Private** networks.
2. In the app: **NAV TEST › Test dash on PC** = that address, pick a mode, **Start**. Phone and PC must be on
   the same Wi-Fi.
3. The page shows the live 480×234 screen, fps / frame size / freezes, and the handlebar switches
   (buttons or keys `+ - ] [ Enter Esc V H W B`; `]` / `[` are double presses).
4. Back to the bike: clear the **Test dash on PC** field (empty = bike).

Script fixes (navcore.js) still arrive with **NAV TEST › Use GitHub › Reload script**, so most fixes need no new build.

**Not covered (needs the bike):** Bluetooth speed (Wi-Fi is faster), the dash's own drawings (top bar, +/−
icons, road-name strip), which physical switch sends which request, and ignition-cycle reconnects. A locked
phone keeps a Wi-Fi socket a little differently from the Bluetooth accessory link, so a locked test that passes
here is a good sign but not proof.
