#!/bin/bash
# Create the KoineMC server in Azure (run once). Needs the Azure CLI and either a signed-in
# `az` or a service principal in AZURE_CLIENT_ID / AZURE_CLIENT_SECRET / AZURE_TENANT_ID
# (ARM_* names also work). Costs money once created: see server/README.md.
#
#   server/bootstrap.sh <region> [dns-label] [scripts-ref]
#   e.g. server/bootstrap.sh eastus koinemc main
set -euo pipefail
LOCATION=${1:?region, e.g. eastus}
LABEL=${2:-koinemc}
REF=${3:-main}
RG=${AZURE_RG:-koinemc-server}
VM=${AZURE_VM:-koinemc-mc}
SIZE=${AZURE_VM_SIZE:-Standard_D2as_v5}   # new subscriptions may have 0 quota for a family: try Standard_D2as_v4
HERE=$(cd "$(dirname "$0")" && pwd)

CID=${AZURE_CLIENT_ID:-${ARM_CLIENT_ID:-}}
SEC=${AZURE_CLIENT_SECRET:-${ARM_CLIENT_SECRET:-}}
TID=${AZURE_TENANT_ID:-${ARM_TENANT_ID:-}}
SUB=${AZURE_SUBSCRIPTION_ID:-${ARM_SUBSCRIPTION_ID:-}}
if ! az account show >/dev/null 2>&1; then
  [ -n "$CID" ] && [ -n "$SEC" ] && [ -n "$TID" ] || { echo "Run 'az login' or set the service principal variables"; exit 1; }
  az login --service-principal -u "$CID" -p "$SEC" --tenant "$TID" -o none
fi
[ -n "$SUB" ] && az account set -s "$SUB"
echo "Subscription: $(az account show --query '[name,id]' -o tsv | tr '\t' ' ')"

az group create -n "$RG" -l "$LOCATION" -o none
KEY=$(mktemp -u)
ssh-keygen -q -t ed25519 -N '' -C koinemc-emergency -f "$KEY"   # only needed if SSH is ever opened

deploy() {
  az deployment group create -g "$RG" -n koinemc -f "$HERE/infra/main.bicep" \
    -p dnsLabel="$LABEL" vmName="$VM" vmSize="$SIZE" scriptsRef="$REF" adminSshPublicKey="$(cat "$KEY.pub")" "$@" \
    --query properties.outputs.address.value -o tsv
}
if ! ADDR=$(deploy); then
  echo "Deployment failed; retrying without the self-stop role (deployer may lack Owner rights)."
  ADDR=$(deploy assignSelfStopRole=false)
  echo "WARNING: idle auto-stop cannot deallocate the VM until someone with Owner rights runs:"
  echo "  az role assignment create --assignee \$(az vm show -g $RG -n $VM --query identity.principalId -o tsv) --role 'Virtual Machine Contributor' --scope \$(az vm show -g $RG -n $VM --query id -o tsv)"
fi
echo "Waiting for VM setup (cloud-init)..."
az vm run-command invoke -g "$RG" -n "$VM" --command-id RunShellScript \
  --scripts "cloud-init status --wait; tail -3 /var/log/cloud-init-output.log" --query "value[0].message" -o tsv
echo
echo "Server address: $ADDR"
echo "Next: build a pack (server/tools/build_pack.py) and run the workflow's deploy action, or"
echo "      az vm run-command invoke -g $RG -n $VM --command-id RunShellScript --scripts \"koine-apply-pack <tag>\""
