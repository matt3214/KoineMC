#!/bin/bash
# Manage the KoineMC Azure server with the Azure CLI (used by the GitHub workflow and by Claude).
#   koine-server.sh status | start | stop | restart | deploy [git ref] | command "<mc command>"
#                   | logs [n] | backup | idle-minutes <n> | update-scripts [git ref]
# Env: AZURE_RG (koinemc-server), AZURE_VM (koinemc-mc), REPO (matt3214/KoineMC),
#      OPENROUTER_API_KEY (optional, written to the server's koinegames.json on deploy)
set -euo pipefail
RG=${AZURE_RG:-koinemc-server}
VM=${AZURE_VM:-koinemc-mc}
REPO=${REPO:-matt3214/KoineMC}
ACTION=${1:-status}
ARG=${2:-}

power() { az vm get-instance-view -g "$RG" -n "$VM" --query "instanceView.statuses[?starts_with(code,'PowerState/')].displayStatus | [0]" -o tsv; }
vmrun() {   # run a shell script on the VM as root and print its output
  az vm run-command invoke -g "$RG" -n "$VM" --command-id RunShellScript --scripts "$1" \
    --query "value[0].message" -o tsv | sed -e 's/^Enable succeeded: *//' -e '/^\[std\(out\|err\)\]$/d'
}
ensure_up() { if [ "$(power)" != "VM running" ]; then echo "Starting VM..."; az vm start -g "$RG" -n "$VM" -o none; fi; }
b64() { printf %s "$1" | base64 -w0; }
wait_mc() { vmrun 'for i in $(seq 1 48); do /opt/minecraft/bin/rcon.py list 2>/dev/null && exit 0; sleep 5; done; echo "still starting"; koine-ctl logs 30'; }

addr=$(az network public-ip show -g "$RG" -n "$VM-ip" --query dnsSettings.fqdn -o tsv 2>/dev/null || echo "?")
echo "VM $VM: $(power) · address $addr"

case "$ACTION" in
  status)
    if [ "$(power)" = "VM running" ]; then vmrun "koine-ctl status"; else echo "Server is stopped (deallocated: no compute cost)."; fi ;;
  start) ensure_up; echo "Waiting for Minecraft..."; wait_mc ;;
  stop)
    if [ "$(power)" = "VM running" ]; then
      vmrun '/opt/minecraft/bin/rcon.py "say §cὉ ὑπηρέτης παύεται — server stopping" >/dev/null 2>&1; sleep 5; systemctl stop minecraft; echo "world saved"' || true
    fi
    az vm deallocate -g "$RG" -n "$VM" -o none; echo "Stopped (deallocated)." ;;
  restart) ensure_up; vmrun "koine-ctl restart"; wait_mc ;;
  deploy)
    ensure_up
    if [ -n "${OPENROUTER_API_KEY:-}" ]; then vmrun "koine-ctl set-key $(b64 "$OPENROUTER_API_KEY")"; fi
    vmrun "koine-apply-pack '${ARG:-main}' '$REPO' 2>&1 | tail -40" ;;
  command) [ -n "$ARG" ] || { echo "usage: command \"<mc command>\""; exit 1; }; ensure_up; vmrun "koine-ctl cmd $(b64 "$ARG")" ;;
  logs) ensure_up; vmrun "koine-ctl logs ${ARG:-80}" ;;
  backup) ensure_up; vmrun "koine-ctl backup" ;;
  idle-minutes) ensure_up; vmrun "koine-ctl idle $(echo "$ARG" | tr -cd 0-9)" ;;
  update-scripts) ensure_up; vmrun "curl -fsSL https://raw.githubusercontent.com/$REPO/${ARG:-main}/server/vm/install.sh | bash -s '${ARG:-main}' '$REPO'" ;;
  *) echo "unknown action $ACTION"; exit 2 ;;
esac
