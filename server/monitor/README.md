# Koine Server Monitor (Windows)

A tray app for the Azure server. Grey = stopped, amber = starting/stopping, green = running.
Tabs: Overview (players, time until auto-stop, nightly stop, uptime and cost, tick time, ping),
Players (online now, last seen, play time and sessions over 14 days), History (each VM run with
players and cost, hours per day chart), Server (pack, CPU, memory, disk, world size, backups),
Console (live server log with chat highlighted; type /commands, or plain text to chat), Log.
Buttons: Start, Stop (saves the world first), Refresh, Back up now, Copy address, A-/A+ zoom
(or Ctrl +/-, Ctrl+0 to reset, Ctrl+mouse wheel). It keeps one text size for a small window and one for
fullscreen, and blends between them as you resize; zooming changes whichever end the window is closer to.
A pop-up when a friend joins, and an optional "Start monitor with Windows" in the tray menu.
Server stats come from `koine-ctl stats` on the VM every 3 minutes and are cached for when it is off.

## Setup (once)
1. In the Azure portal open Cloud Shell (the `>_` icon, Bash) and run:

       az ad sp create-for-rbac --name koinemc-monitor --role "KoineMC Monitor" --years 2 \
         --scopes /subscriptions/2f776ce6-da54-4ec5-9d43-0fc26c36c375/resourceGroups/koinemc-server

   It prints a block with `appId`, `password` and `tenant`. Copy the whole block.
2. Double-click `KoineMonitor.vbs`, click **Sign in...**, paste, Save.

The "KoineMC Monitor" role can only read, start, stop and run status commands on the Koine
server's resource group, nothing else in the subscription. The secret is saved encrypted
(Windows DPAPI) in `%APPDATA%\KoineMonitor`, readable only by your Windows account on this PC.
To revoke it: `az ad sp delete --id <appId>`. The secret expires after 2 years; run step 1 again then.

If there is no saved principal, the monitor falls back to your own `az login`, if you have the Azure CLI.
Closing the window hides it in the tray; right-click the tray icon to exit.
Settings (address, VM, price) can be overridden in a `monitor-config.json` next to the script.
