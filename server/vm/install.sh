#!/bin/bash
# One-time VM setup, run as root by cloud-init. Safe to re-run (updates scripts, keeps world).
# Usage: install.sh <git ref> [repo]
set -euo pipefail
REF=${1:-main}
REPO=${2:-matt3214/KoineMC}
ROOT=/opt/minecraft
RAW="https://raw.githubusercontent.com/$REPO/$REF/server/vm"

export DEBIAN_FRONTEND=noninteractive
command -v java >/dev/null || { apt-get update -q; apt-get install -yq openjdk-21-jre-headless jq curl python3 git; }

id minecraft >/dev/null 2>&1 || useradd --system --home $ROOT --shell /usr/sbin/nologin minecraft
mkdir -p $ROOT/bin $ROOT/server $ROOT/backups

for f in rcon.py koine-apply-pack koine-ctl koine-idle-stop koine-stats koine-geyser; do
  curl -fsSL -o "$ROOT/bin/$f" "$RAW/$f"; chmod 755 "$ROOT/bin/$f"
done
ln -sf $ROOT/bin/koine-ctl /usr/local/bin/koine-ctl
ln -sf $ROOT/bin/koine-apply-pack /usr/local/bin/koine-apply-pack
for f in minecraft.service koine-idle.service koine-idle.timer geyser.service; do
  curl -fsSL -o "/etc/systemd/system/$f" "$RAW/$f"
done
echo "$REF" > $ROOT/scripts-ref

[ -f $ROOT/server.env ] || printf 'MC_MEMORY_MB=5120\nIDLE_MINUTES=30\n' > $ROOT/server.env

SRV=$ROOT/server
echo "eula=true" > $SRV/eula.txt
if [ ! -f $SRV/server.properties ]; then
  cat > $SRV/server.properties <<PROPS
motd=KoineMC
server-port=25565
online-mode=true
white-list=true
enforce-whitelist=true
difficulty=normal
max-players=12
view-distance=10
simulation-distance=8
spawn-protection=0
enable-rcon=true
rcon.port=25575
rcon.password=$(head -c 24 /dev/urandom | base64 | tr -d '/+=')
broadcast-rcon-to-ops=false
require-resource-pack=false
resource-pack-prompt={"text":"KoineMC: Koine Greek names and font"}
PROPS
fi
chown -R minecraft:minecraft $ROOT
chmod 600 $SRV/server.properties

systemctl daemon-reload
systemctl enable minecraft koine-idle.timer
systemctl start koine-idle.timer
echo "install done (scripts from $REF)"
