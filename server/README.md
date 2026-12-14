# KoineMC server on Azure

A Fabric 1.21.11 server for friends, with the Koine mods, that costs money only while it runs.

- **VM**: one `Standard_D2as_v5` (2 vCPU, 8 GB) Ubuntu 24.04 VM, Standard SSD, static IP with a DNS name
  (`<label>.<region>.cloudapp.azure.com`). Only port 25565 is open.
- **Cost** (East US list prices, Dec 2026): about $0.09 per hour while running; when stopped
  (deallocated) about $6 a month for the disk and IP.
- **Auto-stop**: the VM deallocates itself after 30 minutes with no players (`idle-minutes` to change,
  0 = never), plus a daily safety shutdown at 04:00.
- **World backups**: before every deploy (last 7 kept) and with the `backup` action.

## Everyday use

GitHub: **Actions > KoineMC server > Run workflow** (works in the GitHub phone app), pick an action:

| action | does |
|---|---|
| `start` / `stop` | start the VM and wait for Minecraft / save, stop and deallocate |
| `status` | power state, players online, current pack |
| `deploy` | build the pack from this branch, install it on the server, restart, and publish a release with the friends' zip |
| `command` | run a server command, e.g. `whitelist add Steve`, `op Steve`, `say hi` |
| `logs`, `backup`, `restart`, `idle-minutes`, `update-scripts` | as named |

Azure portal or the Azure phone app can also Start/Stop the VM `koinemc-mc`.

From a shell with the Azure CLI signed in: `server/tools/koine-server.sh <action> [arg]`.

## What goes in the pack

`server/pack.json` lists the mods and which side each goes on; Koine mod jars and the resource pack
live in `server/jars/` (the newest version of each mod wins). To roll out a new mod build: add the jar
to `server/jars/`, then run `deploy`. The server offers the KoineMC resource pack to everyone who
joins, so even players without mods see Koine names.

Friends' client: each `deploy` publishes a release with **KoineMC-friends-MultiMC.zip**. In Prism
Launcher or MultiMC: Add Instance > Import > the zip. It has Fabric, Fabric API, Koine Lens, Koine
Numerals, Koine Games, Sodium, Jade, the resource pack, the language set to Koine and the server in
the multiplayer list. The server has a whitelist: add friends with `command` → `whitelist add <name>`.

## Setup (once)

1. `server/bootstrap.sh <region> [dns-label]` with the Azure CLI signed in (or a service principal in
   `AZURE_CLIENT_ID` / `AZURE_CLIENT_SECRET` / `AZURE_TENANT_ID` / `AZURE_SUBSCRIPTION_ID`).
   It creates resource group `koinemc-server` and the VM (`infra/main.bicep`), which installs Java 21
   and the scripts in `server/vm/` through cloud-init.
2. Repository variables for the workflow: `AZURE_CLIENT_ID`, `AZURE_TENANT_ID`,
   `AZURE_SUBSCRIPTION_ID`, `SERVER_ADDRESS`; and either a secret `AZURE_CLIENT_SECRET` or a federated
   credential on the app registration for `repo:matt3214/KoineMC:environment:minecraft` (OIDC).
   The principal needs **Virtual Machine Contributor** on the resource group.
3. Optional secret `OPENROUTER_API_KEY` for the Say-the-name judges in Koine Games.
4. Run `deploy`.

## On the VM

`/opt/minecraft/server` (world, `server.properties`, mods), `/opt/minecraft/backups`,
`koine-ctl` (status, logs, cmd, backup, idle), `koine-apply-pack <ref>`, systemd units `minecraft`
and `koine-idle.timer`. RCON listens on 25575 but the network only allows 25565 in.

## Bedrock and console players (Xbox, PlayStation, Switch, phones, Windows Bedrock)
Geyser standalone runs next to the Fabric server (`geyser.service`, /opt/geyser), always the latest build
so new Bedrock versions keep working. It joins the 1.21.11 server through ViaVersion/ViaFabric, and Floodgate
lets Bedrock players in without a Java account. Bedrock uses NetherNet: TCP **and** UDP 19132 are open.
`koine-apply-pack` updates Geyser and copies `server/jars/*.mcpack` (the Koine Bedrock pack) to it.

- Address: `koinemc.eastus.cloudapp.azure.com`, port `19132`.
- Whitelist a Bedrock player by gamertag: `fwhitelist add <Gamertag>` (they show up in game as `.Gamertag`).
- PlayStation/Xbox/Switch can't add servers: use BedrockConnect (console DNS) or a friend-list bot (MCXboxBroadcast).
