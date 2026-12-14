// KoineMC Minecraft server: one small Linux VM with a stable DNS name.
// Deploy: az deployment group create -g <rg> -f server/infra/main.bicep -p dnsLabel=koinemc
// Stopped (deallocated) it costs only the disk and the IP address.

@description('Azure region, e.g. eastus, centralus, westus2')
param location string = resourceGroup().location

@description('DNS label: the server address becomes <label>.<region>.cloudapp.azure.com')
param dnsLabel string = 'koinemc'

@description('VM size. D2as_v5 = 2 vCPU, 8 GB, not CPU-throttled')
param vmSize string = 'Standard_D2as_v5'

param vmName string = 'koinemc-mc'
param adminUsername string = 'koineadmin'

@description('SSH public key for emergency login (SSH port stays closed unless sshSourceIp is set)')
param adminSshPublicKey string

@description('Optional: your public IP to allow SSH from. Empty = SSH closed (management uses az vm run-command)')
param sshSourceIp string = ''

@description('Git ref of matt3214/KoineMC whose server/vm scripts the VM installs')
param scriptsRef string = 'main'

@description('Daily safety shutdown time (HHmm), empty to disable. The idle timer usually stops it sooner.')
param autoShutdownTime string = '0400'
param autoShutdownTimeZone string = 'Eastern Standard Time'

param osDiskSizeGB int = 32

@description('Give the VM permission to deallocate itself when idle (deployer needs Owner or User Access Administrator)')
param assignSelfStopRole bool = true

var cloudInit = format('''#cloud-config
package_update: true
packages: [openjdk-21-jre-headless, jq, curl, python3, git]
runcmd:
  - curl -fsSL https://raw.githubusercontent.com/matt3214/KoineMC/{0}/server/vm/install.sh -o /root/install.sh
  - bash /root/install.sh {0}
''', scriptsRef)

resource nsg 'Microsoft.Network/networkSecurityGroups@2024-05-01' = {
  name: '${vmName}-nsg'
  location: location
  properties: {
    securityRules: concat([
      {
        name: 'minecraft'
        properties: {
          priority: 100
          direction: 'Inbound'
          access: 'Allow'
          protocol: 'Tcp'
          sourceAddressPrefix: '*'
          sourcePortRange: '*'
          destinationAddressPrefix: '*'
          destinationPortRange: '25565'
        }
      }
      {
        name: 'bedrock-tcp'   // Geyser NetherNet signaling (Bedrock and console players)
        properties: {
          priority: 101
          direction: 'Inbound'
          access: 'Allow'
          protocol: 'Tcp'
          sourceAddressPrefix: '*'
          sourcePortRange: '*'
          destinationAddressPrefix: '*'
          destinationPortRange: '19132'
        }
      }
      {
        name: 'bedrock-udp'   // Geyser NetherNet media
        properties: {
          priority: 102
          direction: 'Inbound'
          access: 'Allow'
          protocol: 'Udp'
          sourceAddressPrefix: '*'
          sourcePortRange: '*'
          destinationAddressPrefix: '*'
          destinationPortRange: '19132'
        }
      }
    ], empty(sshSourceIp) ? [] : [
      {
        name: 'ssh-owner'
        properties: {
          priority: 110
          direction: 'Inbound'
          access: 'Allow'
          protocol: 'Tcp'
          sourceAddressPrefix: sshSourceIp
          sourcePortRange: '*'
          destinationAddressPrefix: '*'
          destinationPortRange: '22'
        }
      }
    ])
  }
}

resource vnet 'Microsoft.Network/virtualNetworks@2024-05-01' = {
  name: '${vmName}-vnet'
  location: location
  properties: {
    addressSpace: { addressPrefixes: ['10.42.0.0/24'] }
    subnets: [
      {
        name: 'default'
        properties: {
          addressPrefix: '10.42.0.0/26'
          networkSecurityGroup: { id: nsg.id }
        }
      }
    ]
  }
}

resource pip 'Microsoft.Network/publicIPAddresses@2024-05-01' = {
  name: '${vmName}-ip'
  location: location
  sku: { name: 'Standard' }
  properties: {
    publicIPAllocationMethod: 'Static'
    dnsSettings: { domainNameLabel: dnsLabel }
  }
}

resource nic 'Microsoft.Network/networkInterfaces@2024-05-01' = {
  name: '${vmName}-nic'
  location: location
  properties: {
    ipConfigurations: [
      {
        name: 'ipconfig1'
        properties: {
          subnet: { id: vnet.properties.subnets[0].id }
          publicIPAddress: { id: pip.id }
          privateIPAllocationMethod: 'Dynamic'
        }
      }
    ]
  }
}

resource vm 'Microsoft.Compute/virtualMachines@2024-07-01' = {
  name: vmName
  location: location
  identity: { type: 'SystemAssigned' }   // lets the idle timer deallocate the VM
  properties: {
    hardwareProfile: { vmSize: vmSize }
    osProfile: {
      computerName: vmName
      adminUsername: adminUsername
      customData: base64(cloudInit)
      linuxConfiguration: {
        disablePasswordAuthentication: true
        ssh: {
          publicKeys: [
            {
              path: '/home/${adminUsername}/.ssh/authorized_keys'
              keyData: adminSshPublicKey
            }
          ]
        }
      }
    }
    storageProfile: {
      imageReference: {
        publisher: 'Canonical'
        offer: 'ubuntu-24_04-lts'
        sku: 'server'
        version: 'latest'
      }
      osDisk: {
        createOption: 'FromImage'
        diskSizeGB: osDiskSizeGB
        managedDisk: { storageAccountType: 'StandardSSD_LRS' }
        deleteOption: 'Delete'
      }
    }
    networkProfile: {
      networkInterfaces: [{ id: nic.id, properties: { deleteOption: 'Delete' } }]
    }
    diagnosticsProfile: { bootDiagnostics: { enabled: true } }
  }
}

resource shutdown 'Microsoft.DevTestLab/schedules@2018-09-15' = if (!empty(autoShutdownTime)) {
  name: 'shutdown-computevm-${vmName}'
  location: location
  properties: {
    status: 'Enabled'
    taskType: 'ComputeVmShutdownTask'
    dailyRecurrence: { time: autoShutdownTime }
    timeZoneId: autoShutdownTimeZone
    targetResourceId: vm.id
    notificationSettings: { status: 'Disabled' }
  }
}

// The VM may deallocate itself (idle timer) through its managed identity.
var vmContributor = subscriptionResourceId('Microsoft.Authorization/roleDefinitions', '9980e02c-c2be-4d73-94e8-173b1dc7cf3c')
resource selfStop 'Microsoft.Authorization/roleAssignments@2022-04-01' = if (assignSelfStopRole) {
  name: guid(vm.id, vmContributor)
  scope: vm
  properties: {
    roleDefinitionId: vmContributor
    principalId: vm.identity.principalId
    principalType: 'ServicePrincipal'
  }
}

output address string = pip.properties.dnsSettings.fqdn
output vmPrincipalId string = vm.identity.principalId
