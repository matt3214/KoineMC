<#
  KoineMC Server Monitor - a small Windows tray app for the Azure Koine server.
    grey  = server stopped (deallocated, no compute cost)
    amber = starting / stopping
    green = running (shows players, version, ping, running time, rough cost)
  Buttons: Start, Stop (saves the world, then deallocates), Details (runs koine-ctl status on the VM).

  Sign-in: its own limited service principal (role "KoineMC Monitor": read/start/stop/run status on this VM only).
  On first run, paste the output of the Cloud Shell command from README.md; it is saved DPAPI-encrypted under
  %APPDATA%\KoineMonitor (only your Windows account can read it). Falls back to `az login` if that is set up instead.
  Run KoineMonitor.cmd, or:  powershell -ExecutionPolicy Bypass -File KoineMonitor.ps1
  Check from a console without the window:  KoineMonitor.ps1 -Test
#>
param([switch]$Test, [switch]$Minimized)

$ErrorActionPreference = 'Stop'
[Net.ServicePointManager]::SecurityProtocol = [Net.ServicePointManager]::SecurityProtocol -bor [Net.SecurityProtocolType]::Tls12
$Cfg = [ordered]@{
  Subscription = '2f776ce6-da54-4ec5-9d43-0fc26c36c375'   # "Sandbox"
  ResourceGroup = 'koinemc-server'
  VmName        = 'koinemc-mc'
  Host          = 'koinemc.eastus.cloudapp.azure.com'
  Port          = 25565
  PricePerHour  = 0.096     # Standard_D2as_v4, East US list price
}
$cfgFile = Join-Path $PSScriptRoot 'monitor-config.json'
if (Test-Path $cfgFile) {
  (Get-Content $cfgFile -Raw | ConvertFrom-Json).PSObject.Properties | ForEach-Object { $Cfg[$_.Name] = $_.Value }
}
$ApiVer = '2024-07-01'
$VmUri = "https://management.azure.com/subscriptions/$($Cfg.Subscription)/resourceGroups/$($Cfg.ResourceGroup)/providers/Microsoft.Compute/virtualMachines/$($Cfg.VmName)"

# ---------------------------------------------------------------- Azure
$script:Token = $null; $script:TokenExp = [datetime]::MinValue; $script:AuthMode = ''
function Find-Az {
  $c = Get-Command az -ErrorAction SilentlyContinue
  if ($c) { return $c.Source }
  foreach ($p in @("$env:ProgramFiles\Microsoft SDKs\Azure\CLI2\wbin\az.cmd", "${env:ProgramFiles(x86)}\Microsoft SDKs\Azure\CLI2\wbin\az.cmd")) {
    if ($p -and (Test-Path $p)) { return $p }
  }
  return $null
}
$CredDir = Join-Path ([Environment]::GetFolderPath('ApplicationData')) 'KoineMonitor'
$CredFile = Join-Path $CredDir 'service-principal.xml'   # DPAPI-encrypted: only your Windows account on this PC can read it
function Get-SavedSp {
  if ($env:KOINE_SP_JSON) { return ($env:KOINE_SP_JSON | ConvertFrom-Json) }   # for testing
  if (-not (Test-Path $CredFile)) { return $null }
  $c = Import-Clixml $CredFile
  $parts = $c.UserName -split '\|'
  [pscustomobject]@{ appId = $parts[0]; tenant = $parts[1]; password = $c.GetNetworkCredential().Password }
}
function Get-SpToken($sp) {
  $body = @{ grant_type = 'client_credentials'; client_id = $sp.appId; client_secret = $sp.password; scope = 'https://management.azure.com/.default' }
  $r = Invoke-RestMethod -Method POST -Uri "https://login.microsoftonline.com/$($sp.tenant)/oauth2/v2.0/token" -Body $body -UseBasicParsing
  return @{ Token = $r.access_token; Exp = (Get-Date).AddSeconds([int]$r.expires_in) }
}
function Save-Sp([string]$pasted) {
  $j = $pasted | ConvertFrom-Json
  if (-not ($j.appId -and $j.password -and $j.tenant)) { throw 'The pasted text needs appId, password and tenant.' }
  [void](Get-SpToken $j)   # proves the secret works before saving it
  if (-not (Test-Path $CredDir)) { [void](New-Item -ItemType Directory $CredDir) }
  $sec = ConvertTo-SecureString $j.password -AsPlainText -Force
  New-Object System.Management.Automation.PSCredential("$($j.appId)|$($j.tenant)", $sec) | Export-Clixml $CredFile
  $script:Token = $null
}
function Get-Token {
  if ($script:Token -and (Get-Date) -lt $script:TokenExp.AddMinutes(-5)) { return $script:Token }
  $sp = Get-SavedSp
  if ($sp) {
    try { $t = Get-SpToken $sp } catch { throw "SPFAIL: $($_.Exception.Message)" }
    $script:Token = $t.Token; $script:TokenExp = $t.Exp; $script:AuthMode = 'sp'; return $script:Token
  }
  $az = Find-Az
  if (-not $az) { throw 'NOCRED' }
  $out = & $az account get-access-token --resource https://management.azure.com/ --subscription $Cfg.Subscription -o json 2>&1
  if ($LASTEXITCODE -ne 0) { throw 'NOCRED' }
  $t = ($out | Out-String) | ConvertFrom-Json
  $script:Token = $t.accessToken
  $script:TokenExp = [datetime]$t.expiresOn
  $script:AuthMode = 'az'
  return $script:Token
}
function Invoke-Arm([string]$Method, [string]$Path, $Body = $null) {
  $h = @{ Authorization = "Bearer $(Get-Token)" }
  $args2 = @{ Method = $Method; Uri = "$VmUri$Path"; Headers = $h; ContentType = 'application/json'; UseBasicParsing = $true }
  if ($Body -ne $null) { $args2.Body = ($Body | ConvertTo-Json -Depth 6) } elseif ($Method -eq 'POST') { $args2.Body = '' }
  return Invoke-WebRequest @args2
}
function Get-VmState {
  $r = Invoke-Arm GET "/instanceView?api-version=$ApiVer"
  $iv = $r.Content | ConvertFrom-Json
  $power = ($iv.statuses | Where-Object { $_.code -like 'PowerState/*' } | Select-Object -First 1)
  $prov = ($iv.statuses | Where-Object { $_.code -like 'ProvisioningState/*' } | Select-Object -First 1)
  [pscustomobject]@{
    Power = if ($power) { $power.code.Substring(11) } else { 'unknown' }   # running, deallocated, starting, deallocating, stopped
    Busy  = ($prov -and $prov.code -like '*/updating')
  }
}

# ---------------------------------------------------------------- Minecraft status ping
function Write-VarInt([System.IO.Stream]$s, [int]$v) {
  $u = [uint32]([bitconverter]::ToUInt32([bitconverter]::GetBytes($v), 0))
  do { $b = [byte]($u -band 0x7F); $u = $u -shr 7; if ($u -ne 0) { $b = $b -bor 0x80 }; $s.WriteByte($b) } while ($u -ne 0)
}
function Read-VarInt([System.IO.Stream]$s) {
  $v = 0; $shift = 0
  while ($true) {
    $b = $s.ReadByte(); if ($b -lt 0) { throw 'closed' }
    $v = $v -bor (($b -band 0x7F) -shl $shift); $shift += 7
    if (($b -band 0x80) -eq 0) { return $v }
    if ($shift -ge 35) { throw 'bad varint' }
  }
}
function Get-McStatus {
  $tcp = New-Object System.Net.Sockets.TcpClient
  try {
    $sw = [Diagnostics.Stopwatch]::StartNew()
    $ar = $tcp.BeginConnect($Cfg.Host, [int]$Cfg.Port, $null, $null)
    if (-not $ar.AsyncWaitHandle.WaitOne(4000)) { throw 'timeout' }
    $tcp.EndConnect($ar)
    $ms = [int]$sw.ElapsedMilliseconds
    $tcp.ReceiveTimeout = 5000
    $ns = $tcp.GetStream()
    $p = New-Object System.IO.MemoryStream
    Write-VarInt $p 0; Write-VarInt $p 774
    $hb = [Text.Encoding]::UTF8.GetBytes($Cfg.Host); Write-VarInt $p $hb.Length; $p.Write($hb, 0, $hb.Length)
    $p.WriteByte([byte](([int]$Cfg.Port -shr 8) -band 0xFF)); $p.WriteByte([byte]([int]$Cfg.Port -band 0xFF))
    Write-VarInt $p 1
    $pkt = New-Object System.IO.MemoryStream
    Write-VarInt $pkt ([int]$p.Length); $pa = $p.ToArray(); $pkt.Write($pa, 0, $pa.Length)
    Write-VarInt $pkt 1; Write-VarInt $pkt 0
    $out = $pkt.ToArray(); $ns.Write($out, 0, $out.Length); $ns.Flush()
    [void](Read-VarInt $ns); [void](Read-VarInt $ns); $len = Read-VarInt $ns
    $buf = New-Object byte[] $len; $got = 0
    while ($got -lt $len) { $n = $ns.Read($buf, $got, $len - $got); if ($n -le 0) { throw 'short read' }; $got += $n }
    $j = [Text.Encoding]::UTF8.GetString($buf) | ConvertFrom-Json
    $names = @(); if ($j.players.sample) { $names = @($j.players.sample | ForEach-Object { $_.name }) }
    $motd = ''
    if ($j.description -is [string]) { $motd = $j.description }
    elseif ($j.description) { $motd = (@($j.description.text) + @($j.description.extra | ForEach-Object { $_.text })) -join '' }
    [pscustomobject]@{ Online = $true; Players = [int]$j.players.online; Max = [int]$j.players.max; Names = $names
                       Version = $j.version.name; Motd = ($motd -replace ([string][char]0xA7 + '.'), ''); PingMs = $ms }
  } catch {
    [pscustomobject]@{ Online = $false; Error = $_.Exception.Message }
  } finally { $tcp.Close() }
}

# ---------------------------------------------------------------- background actions (separate process, keeps the window responsive)
$ActionScript = {
  param($Action, $Token, $VmUri, $ApiVer)
  [Net.ServicePointManager]::SecurityProtocol = [Net.ServicePointManager]::SecurityProtocol -bor [Net.SecurityProtocolType]::Tls12
  $h = @{ Authorization = "Bearer $Token" }
  function Wait-Op($resp) {
    $op = $resp.Headers['Azure-AsyncOperation']; if (-not $op) { $op = $resp.Headers['Location'] }
    if ($op -is [array]) { $op = $op[0] }
    if (-not $op) { return $null }
    for ($i = 0; $i -lt 120; $i++) {
      Start-Sleep 5
      $r = Invoke-WebRequest -Uri $op -Headers $h -UseBasicParsing
      if ($r.StatusCode -eq 200 -and $r.Content) {
        $c = $r.Content | ConvertFrom-Json
        if (-not $c.status -or $c.status -ne 'InProgress') { return $c }
      }
    }
    throw 'timed out waiting for Azure'
  }
  function Post($path, $body) {
    $a = @{ Method = 'POST'; Uri = "$VmUri$path"; Headers = $h; ContentType = 'application/json'; UseBasicParsing = $true; Body = $body }
    Invoke-WebRequest @a
  }
  function RunShell($script) {
    $body = @{ commandId = 'RunShellScript'; script = @($script) } | ConvertTo-Json
    $res = Wait-Op (Post "/runCommand?api-version=$ApiVer" $body)
    $msg = $res.properties.output.value | ForEach-Object { $_.message }
    if (-not $msg) { $msg = $res.output.value | ForEach-Object { $_.message } }
    (($msg -join "`n") -replace 'Enable succeeded: *', '' -replace '\[std(out|err)\]', '').Trim()
  }
  switch ($Action) {
    'start' { [void](Wait-Op (Post "/start?api-version=$ApiVer" '')); 'Server VM started. Minecraft takes about a minute to come up.' }
    'stop' {
      try { [void](RunShell '/opt/minecraft/bin/rcon.py "say Server stopping - world saved" >/dev/null 2>&1; sleep 5; systemctl stop minecraft; echo saved') } catch { }
      [void](Wait-Op (Post "/deallocate?api-version=$ApiVer" ''))
      'Server stopped and deallocated (no compute cost).'
    }
    'boot' { RunShell 'date -u -d "$(uptime -s)" +%Y-%m-%dT%H:%M:%SZ' }
    'details' { RunShell 'koine-ctl status; echo; echo "uptime: $(uptime -p)"; free -m | awk ''/Mem/ {print "memory: " $3 " MB used of " $2 " MB"}''; echo "load: $(cut -d" " -f1-3 /proc/loadavg)"' }
  }
}

# ---------------------------------------------------------------- console test mode
if ($Test) {
  try { $vm = Get-VmState; "VM: $($vm.Power)" } catch { "Azure: $($_.Exception.Message)" }
  $mc = Get-McStatus
  if ($mc.Online) { "Minecraft: $($mc.Players)/$($mc.Max) online [$($mc.Names -join ', ')] $($mc.Version) $($mc.PingMs) ms  '$($mc.Motd)'" }
  else { "Minecraft: offline ($($mc.Error))" }
  if ($env:KOINE_TEST_DETAILS) {
    "booted: " + ([datetime](& $ActionScript 'boot' (Get-Token) $VmUri $ApiVer)).ToLocalTime()
    & $ActionScript 'details' (Get-Token) $VmUri $ApiVer
  }
  return
}

# ---------------------------------------------------------------- window + tray
Add-Type -AssemblyName System.Windows.Forms, System.Drawing
[System.Windows.Forms.Application]::EnableVisualStyles()

$Grey = [Drawing.Color]::FromArgb(140, 140, 140); $Green = [Drawing.Color]::FromArgb(46, 160, 67)
$Amber = [Drawing.Color]::FromArgb(219, 154, 4); $Red = [Drawing.Color]::FromArgb(200, 60, 50)
function New-DotIcon([Drawing.Color]$c) {
  $bmp = New-Object Drawing.Bitmap 32, 32
  $g = [Drawing.Graphics]::FromImage($bmp); $g.SmoothingMode = 'AntiAlias'; $g.Clear([Drawing.Color]::Transparent)
  $g.FillEllipse((New-Object Drawing.SolidBrush $c), 2, 2, 28, 28)
  $f = New-Object Drawing.Font('Times New Roman', 17, [Drawing.FontStyle]::Bold)
  $sf = New-Object Drawing.StringFormat; $sf.Alignment = 'Center'; $sf.LineAlignment = 'Center'
  $g.DrawString([string][char]0x039A, $f, [Drawing.Brushes]::White, (New-Object Drawing.RectangleF(0, 1, 32, 32)), $sf)   # Kappa
  $g.Dispose(); return [Drawing.Icon]::FromHandle($bmp.GetHicon())
}
$Icons = @{ grey = New-DotIcon $Grey; green = New-DotIcon $Green; amber = New-DotIcon $Amber; red = New-DotIcon $Red }

$form = New-Object Windows.Forms.Form
$form.Text = 'Koine Server'; $form.ClientSize = New-Object Drawing.Size(380, 330)
$form.FormBorderStyle = 'FixedSingle'; $form.MaximizeBox = $false; $form.StartPosition = 'CenterScreen'
$form.Font = New-Object Drawing.Font('Segoe UI', 9.5); $form.Icon = $Icons.grey; $form.BackColor = [Drawing.Color]::White

$banner = New-Object Windows.Forms.Panel; $banner.SetBounds(0, 0, 380, 64); $banner.BackColor = $Grey
$title = New-Object Windows.Forms.Label; $title.SetBounds(14, 8, 360, 28); $title.ForeColor = 'White'
$title.Font = New-Object Drawing.Font('Segoe UI Semibold', 14); $title.Text = 'Checking...'
$sub = New-Object Windows.Forms.Label; $sub.SetBounds(15, 38, 360, 20); $sub.ForeColor = 'White'; $sub.Text = $Cfg.Host
$banner.Controls.AddRange(@($title, $sub)); $form.Controls.Add($banner)

$info = New-Object Windows.Forms.Label; $info.SetBounds(14, 74, 352, 116); $info.Font = New-Object Drawing.Font('Segoe UI', 10)
$form.Controls.Add($info)

function New-Btn($text, $x, $w) { $b = New-Object Windows.Forms.Button; $b.Text = $text; $b.SetBounds($x, 214, $w, 34); $form.Controls.Add($b); $b }
$btnStart = New-Btn 'Start' 14 84; $btnStop = New-Btn 'Stop' 104 84; $btnDetails = New-Btn 'Details' 194 84; $btnCopy = New-Btn 'Copy address' 284 84
$btnSignin = New-Object Windows.Forms.Button; $btnSignin.Text = 'Sign in...'; $btnSignin.SetBounds(266, 170, 100, 30); $btnSignin.Visible = $false
$form.Controls.Add($btnSignin); $btnSignin.BringToFront()
$auth = New-Object Windows.Forms.LinkLabel; $auth.SetBounds(14, 192, 352, 18); $auth.Font = New-Object Drawing.Font('Segoe UI', 8.5)
$auth.LinkColor = [Drawing.Color]::FromArgb(0, 102, 204); $form.Controls.Add($auth)
function Set-AuthText {
  if ($script:AuthMode -eq 'sp') { $t = 'Signed in with the koinemc-monitor principal.  Change...' }
  elseif ($script:AuthMode -eq 'az') { $t = 'Signed in with your az login.  Use the service principal...' }
  else { $t = 'Not signed in.  Sign in...' }
  $auth.Text = $t; $i = $t.IndexOf('  ') + 2; $n = $t.Length - $i; $auth.LinkArea = New-Object Windows.Forms.LinkArea -ArgumentList $i, $n
}
$log = New-Object Windows.Forms.TextBox; $log.Multiline = $true; $log.ReadOnly = $true; $log.ScrollBars = 'Vertical'
$log.SetBounds(14, 256, 352, 62); $log.Font = New-Object Drawing.Font('Consolas', 8.5); $log.BackColor = [Drawing.Color]::FromArgb(246, 246, 246)
$form.Controls.Add($log)
function Log($m) { $log.AppendText("$(Get-Date -Format 'HH:mm') $m`r`n") }

$tray = New-Object Windows.Forms.NotifyIcon; $tray.Icon = $Icons.grey; $tray.Text = 'Koine Server'; $tray.Visible = $true
$menu = New-Object Windows.Forms.ContextMenuStrip
$miOpen = $menu.Items.Add('Open'); $miStart = $menu.Items.Add('Start server'); $miStop = $menu.Items.Add('Stop server')
[void]$menu.Items.Add('-')
$miSignin = $menu.Items.Add('Sign in (service principal)...')
$miBoot = New-Object Windows.Forms.ToolStripMenuItem 'Start monitor with Windows'; [void]$menu.Items.Add($miBoot)
$miExit = $menu.Items.Add('Exit'); $tray.ContextMenuStrip = $menu

$startupLnk = Join-Path ([Environment]::GetFolderPath('Startup')) 'Koine Server Monitor.lnk'
$miBoot.Checked = Test-Path $startupLnk
$miBoot.Add_Click({
  if (Test-Path $startupLnk) { Remove-Item $startupLnk; $miBoot.Checked = $false }
  else {
    $ws = New-Object -ComObject WScript.Shell; $l = $ws.CreateShortcut($startupLnk)
    $l.TargetPath = 'powershell.exe'; $l.WorkingDirectory = $PSScriptRoot; $l.WindowStyle = 7
    $l.Arguments = "-NoProfile -WindowStyle Hidden -ExecutionPolicy Bypass -File `"$PSCommandPath`" -Minimized"
    $l.Save(); $miBoot.Checked = $true
  }
})

$script:BootTime = $null; $script:State = 'unknown'; $script:Job = $null; $script:JobName = ''; $script:LastNames = $null; $script:ReallyExit = $false
function Show-Form { $form.Show(); $form.WindowState = 'Normal'; $form.Activate() }
function Set-Look([string]$color, [string]$head, [string]$body, [string]$tip) {
  $banner.BackColor = switch ($color) { 'green' { $Green } 'amber' { $Amber } 'red' { $Red } default { $Grey } }
  $title.Text = $head; $info.Text = $body; $form.Icon = $Icons[$color]; $tray.Icon = $Icons[$color]
  if ($tip.Length -gt 63) { $tip = $tip.Substring(0, 63) }; $tray.Text = $tip
}
function Set-Buttons {
  $busy = $script:Job -ne $null
  $btnStart.Enabled = (-not $busy) -and ($script:State -in 'deallocated', 'stopped')
  $btnStop.Enabled = (-not $busy) -and ($script:State -eq 'running')
  $btnDetails.Enabled = (-not $busy) -and ($script:State -eq 'running')
  $miStart.Enabled = $btnStart.Enabled; $miStop.Enabled = $btnStop.Enabled
}

function Refresh-Status {
  try { Refresh-Core; Set-AuthText } catch { Log "error (line $($_.InvocationInfo.ScriptLineNumber)): $($_.Exception.Message)" }
}
function Refresh-Core {
  try { $vm = Get-VmState }
  catch {
    $m = $_.Exception.Message
    if ($m -eq 'NOCRED') { Set-Look 'red' 'Not set up yet' "Right-click the tray icon (or click Sign in) and paste the`nservice principal text from Azure Cloud Shell.`nSee README.md for the one command to run." 'Koine Server: not set up'; $btnSignin.Visible = $true }
    elseif ($m -like 'SPFAIL*') { Set-Look 'red' 'Sign-in failed' "The saved service principal didn't work (secret expired or deleted?).`nClick Sign in to paste a new one.`n`n$($m.Substring(8))" 'Koine Server: sign-in failed'; $btnSignin.Visible = $true }
    else { Set-Look 'red' 'Cannot reach Azure' $m 'Koine Server: Azure error' }
    $script:State = 'unknown'; Set-Buttons; return
  }
  $btnSignin.Visible = $false; $auth.BringToFront()
  $script:State = $vm.Power
  if ($vm.Power -ne 'running') { $script:BootTime = $null }
  if ($vm.Power -eq 'running') {
    $mc = Get-McStatus
    $hrs = 0; $sinceTxt = ''
    if (-not $script:BootTime -and -not $script:Job) { Start-Action 'boot' }
    if ($script:BootTime) { $hrs = ((Get-Date) - $script:BootTime).TotalHours; $sinceTxt = "Running since $($script:BootTime.ToString('h:mm tt')) ($([math]::Floor($hrs))h $([int](($hrs % 1) * 60))m, about `$$('{0:N2}' -f ($hrs * $Cfg.PricePerHour)))" }
    if ($mc.Online) {
      $names = if ($mc.Names.Count) { $mc.Names -join ', ' } else { 'nobody yet' }
      $body = "Players: $($mc.Players) / $($mc.Max)  ($names)`nMinecraft $($mc.Version)   ping $($mc.PingMs) ms`n$($mc.Motd)`n`n$sinceTxt`nStops by itself after 30 min with nobody online."
      Set-Look 'green' "Running - $($mc.Players) online" $body "Koine: $($mc.Players) online ($names)"
      $now = @($mc.Names)
      if ($script:LastNames -ne $null) {
        $joined = @($now | Where-Object { $script:LastNames -notcontains $_ })
        if ($joined.Count) { $tray.ShowBalloonTip(4000, 'Koine Server', "$($joined -join ', ') joined", 'Info') }
      }
      $script:LastNames = $now
    } else {
      Set-Look 'amber' 'VM on, Minecraft starting' "The VM is running but Minecraft isn't answering yet ($($mc.Error)).`nIt usually takes about a minute after Start.`n`n$sinceTxt" 'Koine: Minecraft starting'
    }
  } elseif ($vm.Power -in 'starting', 'deallocating', 'stopping') {
    Set-Look 'amber' ((Get-Culture).TextInfo.ToTitleCase($vm.Power) + '...') 'Azure is working on it.' "Koine: $($vm.Power)"; $script:LastNames = $null
  } else {
    Set-Look 'grey' 'Stopped' "The server is off (deallocated), so it isn't costing compute.`nOnly the disk and address cost money (about `$6/month).`n`nClick Start to bring it up; friends can join about two minutes later." 'Koine Server: stopped'
    $script:LastNames = $null
  }
  Set-Buttons
}

function Start-Action([string]$action) {
  if ($script:Job) { return }
  try { $tok = Get-Token } catch { Refresh-Status; return }
  $script:JobName = $action
  $script:Job = Start-Job -ScriptBlock $ActionScript -ArgumentList $action, $tok, $VmUri, $ApiVer
  if ($action -ne 'boot') { Log "$action..." }
  if ($action -eq 'start') { Set-Look 'amber' 'Starting...' 'Starting the VM. Minecraft comes up about a minute after.' 'Koine: starting' }
  if ($action -eq 'stop') { Set-Look 'amber' 'Stopping...' 'Saving the world, then deallocating the VM.' 'Koine: stopping' }
  Set-Buttons
}
function Show-Signin {
  $d = New-Object Windows.Forms.Form; $d.Text = 'Koine Server - sign in'; $d.ClientSize = New-Object Drawing.Size(460, 250)
  $d.FormBorderStyle = 'FixedDialog'; $d.StartPosition = 'CenterParent'; $d.MaximizeBox = $false; $d.MinimizeBox = $false; $d.Font = $form.Font
  $l = New-Object Windows.Forms.Label; $l.SetBounds(12, 10, 436, 40)
  $l.Text = 'Paste the text that the Cloud Shell command printed (the block with appId, password and tenant). It is saved encrypted for your Windows account only.'
  $t = New-Object Windows.Forms.TextBox; $t.Multiline = $true; $t.SetBounds(12, 54, 436, 140); $t.Font = New-Object Drawing.Font('Consolas', 9)
  $ok = New-Object Windows.Forms.Button; $ok.Text = 'Save'; $ok.SetBounds(276, 206, 82, 30)
  $cancel = New-Object Windows.Forms.Button; $cancel.Text = 'Cancel'; $cancel.SetBounds(366, 206, 82, 30); $cancel.DialogResult = 'Cancel'
  $ok.Add_Click({
    try { Save-Sp $t.Text; $d.DialogResult = 'OK'; $d.Close() }
    catch { [Windows.Forms.MessageBox]::Show("That didn't work: $($_.Exception.Message)", 'Koine Server', 'OK', 'Warning') | Out-Null }
  })
  $d.Controls.AddRange(@($l, $t, $ok, $cancel)); $d.AcceptButton = $null; $d.CancelButton = $cancel
  if ($d.ShowDialog($form) -eq 'OK') { $btnSignin.Visible = $false; $t.Text = ''; Log 'signed in'; Refresh-Status }
  $d.Dispose()
}
$auth.Add_LinkClicked({ Show-Signin }); $btnSignin.Add_Click({ Show-Signin }); $miSignin.Add_Click({ Show-Form; Show-Signin })
$btnStart.Add_Click({ Start-Action 'start' }); $miStart.Add_Click({ Start-Action 'start' })
$btnStop.Add_Click({
  $n = 0; if ($script:LastNames) { $n = $script:LastNames.Count }
  $q = if ($n) { "$n player(s) are online. Stop the server anyway?" } else { 'Stop the server?' }
  if ([Windows.Forms.MessageBox]::Show($q, 'Koine Server', 'YesNo', 'Question') -eq 'Yes') { Start-Action 'stop' }
})
$miStop.Add_Click({ Show-Form; $btnStop.PerformClick() })
$btnDetails.Add_Click({ Start-Action 'details' })
$btnCopy.Add_Click({ [Windows.Forms.Clipboard]::SetText($Cfg.Host); Log 'address copied' })
$miOpen.Add_Click({ Show-Form }); $tray.Add_DoubleClick({ Show-Form })
$miExit.Add_Click({ $script:ReallyExit = $true; $form.Close() })
$form.Add_FormClosing({ param($s, $e)
  if (-not $script:ReallyExit -and $e.CloseReason -eq 'UserClosing') { $e.Cancel = $true; $form.Hide(); return }
  $tray.Visible = $false
})

$poll = New-Object Windows.Forms.Timer; $poll.Interval = 30000
$poll.Add_Tick({ Refresh-Status })
$jobTimer = New-Object Windows.Forms.Timer; $jobTimer.Interval = 2000
$jobTimer.Add_Tick({
  if (-not $script:Job) { return }
  if ($script:JobName -in 'start', 'stop' -and $poll.Interval -ne 10000) { $poll.Interval = 10000 }
  if ($script:Job.State -in 'Completed', 'Failed', 'Stopped') {
    $out = Receive-Job $script:Job -ErrorAction SilentlyContinue -ErrorVariable jerr
    if ($jerr) { Log "$($script:JobName) failed: $($jerr[0])" }
    if ($script:JobName -eq 'boot') { try { $script:BootTime = ([datetime](($out | Out-String).Trim())).ToLocalTime() } catch { } }
    elseif ($script:JobName -eq 'details' -and $out) { $log.Clear(); $log.AppendText((($out | Out-String).Trim() -replace "`r?`n", "`r`n")) }
    elseif ($out) { Log (($out | Out-String).Trim()) }
    Remove-Job $script:Job -Force; $script:Job = $null; $poll.Interval = 30000
    Refresh-Status
  }
})
$form.Add_Shown({ Refresh-Status; $poll.Start(); $jobTimer.Start() })

if ($Minimized) {
  $form.WindowState = 'Minimized'; $form.ShowInTaskbar = $false
  $form.Add_Shown({ $form.Hide(); $form.ShowInTaskbar = $true })
}
[Windows.Forms.Application]::Run($form)
