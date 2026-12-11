# Koine Server Monitor (Windows)

A tray app for the Azure server. Grey = stopped, amber = starting/stopping, green = running
(players and names, version, ping, how long it has been up and roughly what that cost).
Start and Stop buttons (Stop saves the world first), Details (pack, memory, load, disk),
a pop-up when a friend joins, and an optional "Start monitor with Windows" in the tray menu.

## Setup (once)
1. Install the Azure CLI: `winget install -e --id Microsoft.AzureCLI`
2. Open a new terminal and run `az login`, signing in with the account that owns the subscription.
3. Double-click `KoineMonitor.cmd`.

It uses your own Azure CLI sign-in, so nothing secret is stored in these files.
Closing the window hides it in the tray; right-click the tray icon to exit.
Settings (address, VM, price) can be overridden in a `monitor-config.json` next to the script.
