<#
  KoineMC Server Monitor - a small Windows tray app for the Azure Koine server.
    grey  = server stopped (deallocated, no compute cost)
    amber = starting / stopping
    green = running (shows players, version, ping, running time, rough cost)
  Tabs: Overview (players, auto-stop countdown, uptime, cost), Players, History (VM runs, hours per day), Server,
  Console (live server log and chat, type /commands or chat), Log.
  Buttons: Start, Stop (saves the world, then deallocates), Refresh, Back up now, Copy address, A-/A+ zoom
  (also Ctrl +/-, Ctrl+0, Ctrl+mouse wheel; remembered in %APPDATA%\KoineMonitor\settings.json).

  Sign-in: its own limited service principal (role "KoineMC Monitor": read/start/stop/run status on this VM only).
  On first run, paste the output of the Cloud Shell command from README.md; it is saved DPAPI-encrypted under
  %APPDATA%\KoineMonitor (only your Windows account can read it). Falls back to `az login` if that is set up instead.
  Run KoineMonitor.vbs (no console window), or:  powershell -ExecutionPolicy Bypass -File KoineMonitor.ps1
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
  param($Action, $Token, $VmUri, $ApiVer, $Arg)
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
    'stats' { RunShell 'koine-ctl stats 2>/dev/null || echo "{}"' }
    'backup' { RunShell 'koine-ctl backup 2>&1 | tail -3' }
    'console' {
      $c = ''
      if ($Arg) { $c = "echo '>>RESP'; koine-ctl cmd $Arg 2>&1 | head -c 900; echo; " }
      RunShell ($c + "echo '>>LOG'; tail -n 60 /opt/minecraft/server/logs/latest.log | tail -c 2800 | tail -n +2")
    }
  }
}

# ---------------------------------------------------------------- numbers for the window (pure functions, testable with -Test)
$Epoch = New-Object DateTime -ArgumentList 1970, 1, 1, 0, 0, 0, ([DateTimeKind]::Utc)
function FromUnix($s) { if ($s -eq $null) { return $null }; return $Epoch.AddSeconds([double]$s).ToLocalTime() }
function ToUnix([datetime]$d) { return [long]($d.ToUniversalTime() - $Epoch).TotalSeconds }
function Fmt-Span([double]$sec) {
  if ($sec -lt 0) { $sec = 0 }
  $ts = [TimeSpan]::FromSeconds($sec)
  if ($ts.TotalDays -ge 1) { return '{0}d {1}h' -f [math]::Floor($ts.TotalDays), $ts.Hours }
  if ($ts.TotalHours -ge 1) { return '{0}h {1}m' -f [math]::Floor($ts.TotalHours), $ts.Minutes }
  return '{0} min' -f [math]::Max(0, [math]::Round($ts.TotalMinutes))
}
function Fmt-Time($d) {
  if ($d -eq $null) { return '-' }
  if ($d.Date -eq (Get-Date).Date) { return $d.ToString('h:mm tt') }
  if ($d.Date -eq (Get-Date).Date.AddDays(-1)) { return 'yesterday ' + $d.ToString('h:mm tt') }
  return $d.ToString('ddd MMM d, h:mm tt')
}
function Fmt-Money([double]$x) { return '$' + ('{0:N2}' -f $x) }

function Get-NightlyStop {
  # Azure auto-shutdown: 04:00 Eastern every day
  try { $tz = [TimeZoneInfo]::FindSystemTimeZoneById('Eastern Standard Time') } catch { $tz = [TimeZoneInfo]::FindSystemTimeZoneById('America/New_York') }
  $nowEt = [TimeZoneInfo]::ConvertTime((Get-Date), $tz)
  $t = $nowEt.Date.AddHours(4); if ($t -le $nowEt) { $t = $t.AddDays(1) }
  $utc = [TimeZoneInfo]::ConvertTimeToUtc([DateTime]::SpecifyKind($t, [DateTimeKind]::Unspecified), $tz)
  return $utc.ToLocalTime()
}
function Get-IdleStop($stats, [int]$playersNow) {
  # When the idle timer will deallocate the VM (it checks every 5 minutes). $null while people are online.
  if ($playersNow -gt 0 -or -not $stats -or -not $stats.idle -or [int]$stats.idle.limit -eq 0) { return $null }
  $now = ToUnix (Get-Date)
  $next = $stats.idle.next_check; if (-not $next) { $next = $now + 300 }
  $next = [long]$next; while ($next -lt $now) { $next += 300 }
  $limit = [long]$stats.idle.limit * 60
  if ($stats.idle.since) { $target = [long]$stats.idle.since + $limit } else { $target = $next + $limit }
  $t = $next; while ($t -lt $target) { $t += 300 }
  return FromUnix $t
}
function Get-RunCost($stats) {
  # VM runs in the last 14 days: hours and cost
  $sec = 0.0; $now = ToUnix (Get-Date)
  foreach ($b in @($stats.bt)) { if ($b) { $end = $b[1]; if ($end -eq $null) { $end = $now }; $sec += [double]$end - [double]$b[0] } }
  return @{ Hours = $sec / 3600; Cost = $sec / 3600 * $Cfg.PricePerHour }
}
function Get-Overview($vm, $mc, $stats, $statsLive) {
  $L = New-Object System.Collections.ArrayList
  $now = Get-Date
  if ($vm.Power -eq 'running') {
    if ($mc.Online) {
      $names = if ($mc.Names.Count) { $mc.Names -join ', ' } else { 'nobody' }
      [void]$L.Add(@('Players', "$($mc.Players) of $($mc.Max) online: $names"))
      $on = @($stats.on | Where-Object { $_ -and $_[1] })
      foreach ($o in $on) { [void]$L.Add(@('', "$($o[0]) on for $(Fmt-Span ((ToUnix $now) - [long]$o[1]))")) }
    } else { [void]$L.Add(@('Players', "Minecraft not answering yet ($($mc.Error))")) }
    $idle = Get-IdleStop $stats ([int]$mc.Players)
    $lim = 30; if ($stats -and $stats.idle) { $lim = $stats.idle.limit }
    if ($mc.Online -and $mc.Players -gt 0) { [void]$L.Add(@('Auto-stop', "$lim min after the last player leaves")) }
    elseif ($idle) {
      $since = if ($stats.idle.since) { " (empty since $(Fmt-Time (FromUnix $stats.idle.since)))" } else { '' }
      [void]$L.Add(@('Auto-stop', "in about $(Fmt-Span (($idle - $now).TotalSeconds)), at $(Fmt-Time $idle)$since"))
    } elseif (-not $stats) { [void]$L.Add(@('Auto-stop', 'waiting for server stats...')) }
    $night = Get-NightlyStop
    [void]$L.Add(@('Nightly stop', "$(Fmt-Time $night) (in $(Fmt-Span (($night - $now).TotalSeconds)))"))
    if ($stats -and $stats.boot) {
      $boot = FromUnix $stats.boot; $run = ($now - $boot).TotalSeconds
      [void]$L.Add(@('Up', "$(Fmt-Span $run) (since $(Fmt-Time $boot)), this run about $(Fmt-Money ($run / 3600 * $Cfg.PricePerHour))"))
    }
    if ($stats -and $stats.mc.mspt -ne $null) {
      $tick = "tick $($stats.mc.mspt) ms avg, P95 $($stats.mc.p95) ms (limit 50)"
      if ($stats.on.Count -eq 0) { $tick += ', paused while empty' }
      [void]$L.Add(@('Performance', "$tick; ping $($mc.PingMs) ms"))
    } elseif ($mc.Online) { [void]$L.Add(@('Ping', "$($mc.PingMs) ms")) }
    if ($mc.Online) { [void]$L.Add(@('Version', "Minecraft $($mc.Version)   $($mc.Motd)")) }
  } else {
    [void]$L.Add(@('Status', 'Off (deallocated): no compute cost. Disk and address are about $6/month.'))
    if ($stats -and $stats.t) { [void]$L.Add(@('Last seen on', (Fmt-Time (FromUnix $stats.t)))) }
    [void]$L.Add(@('To play', 'Click Start; friends can join about two minutes later.'))
  }
  if ($stats) {
    $rc = Get-RunCost $stats
    [void]$L.Add(@('Last 14 days', "$('{0:N1}' -f $rc.Hours) h running, about $(Fmt-Money $rc.Cost) compute + storage"))
    $top = @($stats.pl | Select-Object -First 3 | ForEach-Object { "$($_[0]) $(Fmt-Span ([double]$_[2] * 60))" })
    if ($top.Count) { [void]$L.Add(@('Top players', ($top -join ', '))) }
    if (-not $statsLive) { [void]$L.Add(@('', "(server stats as of $(Fmt-Time (FromUnix $stats.t)))")) }
  }
  return $L
}

# ---------------------------------------------------------------- local cache of the last server stats
$StatsFile = Join-Path $CredDir 'last-stats.json'
function Load-Stats { try { if (Test-Path $StatsFile) { return (Get-Content $StatsFile -Raw | ConvertFrom-Json) } } catch { }; return $null }
function Save-Stats([string]$json) {
  try { if (-not (Test-Path $CredDir)) { [void](New-Item -ItemType Directory $CredDir) }; Set-Content -Path $StatsFile -Value $json -Encoding UTF8 } catch { }
}

# ---------------------------------------------------------------- console test mode
if ($Test) {
  try { $vm = Get-VmState; "VM: $($vm.Power)" } catch { "Azure: $($_.Exception.Message)"; $vm = [pscustomobject]@{ Power = 'unknown' } }
  $mc = Get-McStatus
  if ($mc.Online) { "Minecraft: $($mc.Players)/$($mc.Max) online [$($mc.Names -join ', ')] $($mc.Version) $($mc.PingMs) ms" }
  else { "Minecraft: offline ($($mc.Error))" }
  if ($env:KOINE_TEST_CONSOLE) { & $ActionScript 'console' (Get-Token) $VmUri $ApiVer ([Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($env:KOINE_TEST_CONSOLE))); return }
  $stats = $null
  if ($env:KOINE_TEST_STATS) { $stats = Get-Content $env:KOINE_TEST_STATS -Raw | ConvertFrom-Json }
  elseif ($vm.Power -eq 'running') { $raw = & $ActionScript 'stats' (Get-Token) $VmUri $ApiVer; $raw; $stats = $raw | ConvertFrom-Json }
  if ($env:KOINE_TEST_PLAYERS) { $mc = [pscustomobject]@{ Online = $true; Players = [int]$env:KOINE_TEST_PLAYERS; Max = 12; Names = @(); PingMs = 30; Version = '1.21.11'; Motd = 'KoineMC' } }
  foreach ($r in (Get-Overview $vm $mc $stats $true)) { '{0,-14} {1}' -f $r[0], $r[1] }
  return
}

# ---------------------------------------------------------------- window + tray
# Hide our own console window if one is showing (Windows Terminal ignores -WindowStyle Hidden)
try {
  Add-Type -Namespace KoineWin -Name Native -MemberDefinition '[DllImport("kernel32.dll")] public static extern System.IntPtr GetConsoleWindow(); [DllImport("user32.dll")] public static extern bool ShowWindow(System.IntPtr h, int n); [DllImport("shell32.dll", CharSet = CharSet.Unicode)] public static extern int SetCurrentProcessExplicitAppUserModelID(string id);'
  $cw = [KoineWin.Native]::GetConsoleWindow(); if ($cw -ne [IntPtr]::Zero) { [void][KoineWin.Native]::ShowWindow($cw, 0) }
  # Own taskbar identity, so the taskbar shows our window icon instead of grouping under PowerShell
  [void][KoineWin.Native]::SetCurrentProcessExplicitAppUserModelID('KoineMC.ServerMonitor')
} catch { }
Add-Type -AssemblyName System.Windows.Forms, System.Drawing
$HaveChart = $true
try { Add-Type -AssemblyName System.Windows.Forms.DataVisualization } catch { $HaveChart = $false }
[System.Windows.Forms.Application]::EnableVisualStyles()

$Grey = [Drawing.Color]::FromArgb(140, 140, 140); $Green = [Drawing.Color]::FromArgb(46, 160, 67)
$Amber = [Drawing.Color]::FromArgb(219, 154, 4); $Red = [Drawing.Color]::FromArgb(200, 60, 50)
function New-DotIcon([Drawing.Color]$c) {
  $bmp = New-Object Drawing.Bitmap -ArgumentList 32, 32
  $g = [Drawing.Graphics]::FromImage($bmp); $g.SmoothingMode = 'AntiAlias'; $g.Clear([Drawing.Color]::Transparent)
  $g.FillEllipse((New-Object Drawing.SolidBrush -ArgumentList $c), 2, 2, 28, 28)
  $f = New-Object Drawing.Font -ArgumentList 'Times New Roman', 17, ([Drawing.FontStyle]::Bold)
  $sf = New-Object Drawing.StringFormat; $sf.Alignment = 'Center'; $sf.LineAlignment = 'Center'
  $g.DrawString([string][char]0x039A, $f, [Drawing.Brushes]::White, (New-Object Drawing.RectangleF -ArgumentList 0, 1, 32, 32), $sf)   # Kappa
  $g.Dispose(); return [Drawing.Icon]::FromHandle($bmp.GetHicon())
}
$Icons = @{ grey = New-DotIcon $Grey; green = New-DotIcon $Green; amber = New-DotIcon $Amber; red = New-DotIcon $Red }
function Font([string]$name, [double]$size) { return New-Object Drawing.Font -ArgumentList $name, $size }

$W = 600
$form = New-Object Windows.Forms.Form
$form.Text = 'Koine Server'; $form.ClientSize = New-Object Drawing.Size -ArgumentList $W, 560
$form.FormBorderStyle = 'Sizable'; $form.MinimumSize = New-Object Drawing.Size -ArgumentList 560, 480
$form.StartPosition = 'CenterScreen'; $form.Font = Font 'Segoe UI' 9.5; $form.Icon = $Icons.grey; $form.BackColor = [Drawing.Color]::White

$banner = New-Object Windows.Forms.Panel; $banner.Dock = 'Top'; $banner.Height = 66; $banner.BackColor = $Grey
$title = New-Object Windows.Forms.Label; $title.SetBounds(14, 8, 560, 28); $title.ForeColor = 'White'; $title.Font = Font 'Segoe UI Semibold' 14; $title.Text = 'Checking...'
$sub = New-Object Windows.Forms.Label; $sub.SetBounds(15, 38, 560, 20); $sub.ForeColor = 'White'; $sub.Text = $Cfg.Host
$banner.Controls.AddRange(@($title, $sub))

$bar = New-Object Windows.Forms.FlowLayoutPanel; $bar.Dock = 'Top'; $bar.Height = 44; $bar.Padding = New-Object Windows.Forms.Padding -ArgumentList 8, 6, 8, 0
function New-Btn($text, $w) { $b = New-Object Windows.Forms.Button; $b.Text = $text; $b.Width = $w; $b.Height = 32; $bar.Controls.Add($b); $b }
$btnStart = New-Btn 'Start' 80; $btnStop = New-Btn 'Stop' 80; $btnRefresh = New-Btn 'Refresh' 80; $btnBackup = New-Btn 'Back up now' 100; $btnCopy = New-Btn 'Copy address' 105
$btnSignin = New-Btn 'Sign in...' 85; $btnSignin.Visible = $false
$btnZoomOut = New-Btn 'A-' 40; $btnZoomIn = New-Btn 'A+' 40

$auth = New-Object Windows.Forms.LinkLabel; $auth.Dock = 'Bottom'; $auth.Height = 22; $auth.Padding = New-Object Windows.Forms.Padding -ArgumentList 10, 3, 0, 0
$auth.Font = Font 'Segoe UI' 8.5; $auth.LinkColor = [Drawing.Color]::FromArgb(0, 102, 204)

$tabs = New-Object Windows.Forms.TabControl; $tabs.Dock = 'Fill'
function New-Tab($name) { $t = New-Object Windows.Forms.TabPage; $t.Text = $name; $t.BackColor = [Drawing.Color]::White; $t.Padding = New-Object Windows.Forms.Padding -ArgumentList 6; $tabs.TabPages.Add($t); $t }
function New-List($parent, [string[]]$cols, [int[]]$widths) {
  $lv = New-Object Windows.Forms.ListView; $lv.View = 'Details'; $lv.FullRowSelect = $true; $lv.Dock = 'Fill'; $lv.BorderStyle = 'None'
  $lv.HeaderStyle = 'Nonclickable'
  for ($i = 0; $i -lt $cols.Count; $i++) { [void]$lv.Columns.Add($cols[$i], $widths[$i]) }
  $parent.Controls.Add($lv); $lv
}
function Fill-List($lv, $rows) {
  $lv.BeginUpdate(); $lv.Items.Clear()
  foreach ($r in $rows) {
    $it = New-Object Windows.Forms.ListViewItem -ArgumentList ([string]$r[0])
    for ($i = 1; $i -lt $r.Count; $i++) { [void]$it.SubItems.Add([string]$r[$i]) }
    [void]$lv.Items.Add($it)
  }
  $lv.EndUpdate()
}

$tabOver = New-Tab 'Overview'; $lvOver = New-List $tabOver @('', '') @(110, 450); $lvOver.HeaderStyle = 'None'; $lvOver.Font = Font 'Segoe UI' 10
$tabPl = New-Tab 'Players'; $lvPl = New-List $tabPl @('Player', 'Status', 'Play time (14 days)', 'Sessions') @(130, 210, 130, 70)
$tabHist = New-Tab 'History'
$lvHist = New-List $tabHist @('Day', 'Started', 'Stopped', 'Length', 'Peak', 'Players', 'Cost') @(90, 75, 75, 65, 45, 150, 55)
if ($HaveChart) {
  $chart = New-Object Windows.Forms.DataVisualization.Charting.Chart; $chart.Dock = 'Top'; $chart.Height = 170
  $area = New-Object Windows.Forms.DataVisualization.Charting.ChartArea -ArgumentList 'a'
  $area.AxisX.MajorGrid.Enabled = $false; $area.AxisY.MajorGrid.LineColor = [Drawing.Color]::FromArgb(230, 230, 230)
  $area.AxisY.Title = 'hours running'; $area.AxisX.Interval = 1; $area.AxisX.LabelStyle.Font = Font 'Segoe UI' 7.5
  $chart.ChartAreas.Add($area)
  $series = New-Object Windows.Forms.DataVisualization.Charting.Series -ArgumentList 'hours'
  $series.ChartType = 'Column'; $series.Color = $Green; $series.IsValueShownAsLabel = $false
  $chart.Series.Add($series)
  $tabHist.Controls.Add($chart); $chart.SendToBack(); $lvHist.BringToFront()
}
$tabSrv = New-Tab 'Server'; $lvSrv = New-List $tabSrv @('', '') @(140, 420); $lvSrv.HeaderStyle = 'None'
$tabCon = New-Tab 'Console'
$conIn = New-Object Windows.Forms.TextBox; $conIn.Dock = 'Fill'; $conIn.Font = Font 'Consolas' 10
$conSend = New-Object Windows.Forms.Button; $conSend.Text = 'Send'; $conSend.Dock = 'Right'; $conSend.Width = 70
$conBar = New-Object Windows.Forms.Panel; $conBar.Dock = 'Bottom'; $conBar.Height = 28
$conBar.Controls.Add($conIn); $conBar.Controls.Add($conSend)
$conHelp = New-Object Windows.Forms.Label; $conHelp.Dock = 'Bottom'; $conHelp.Height = 20; $conHelp.ForeColor = [Drawing.Color]::DimGray
$conHelp.Font = Font 'Segoe UI' 8.5; $conHelp.Text = 'Commands start with / (e.g. /list, /time set day). Other text is sent as chat. Each round trip takes ~10-20 s.'
$conOut = New-Object Windows.Forms.RichTextBox; $conOut.Dock = 'Fill'; $conOut.ReadOnly = $true; $conOut.Font = Font 'Consolas' 9
$conOut.BackColor = [Drawing.Color]::FromArgb(24, 24, 28); $conOut.ForeColor = [Drawing.Color]::FromArgb(210, 210, 210); $conOut.BorderStyle = 'None'; $conOut.WordWrap = $true
$tabCon.Controls.Add($conOut); $tabCon.Controls.Add($conHelp); $tabCon.Controls.Add($conBar)
$script:ConLog = ''; $script:Transcript = New-Object System.Collections.ArrayList; $script:Hist = New-Object System.Collections.ArrayList; $script:HistI = 0
$script:Pending = New-Object System.Collections.Queue
function Add-ConLine([string]$line) {
  $c = [Drawing.Color]::FromArgb(210, 210, 210)
  if ($line -match '^\[[\d:]+\] \[Server thread/INFO\]: (\[Not Secure\] )?<') { $c = [Drawing.Color]::FromArgb(255, 214, 102) }      # chat
  elseif ($line -match 'joined the game|left the game') { $c = [Drawing.Color]::FromArgb(120, 200, 120) }
  elseif ($line -match '/WARN\]|/ERROR\]') { $c = [Drawing.Color]::FromArgb(240, 120, 100) }
  elseif ($line -like '> *') { $c = [Drawing.Color]::FromArgb(120, 180, 255) }
  $conOut.SelectionStart = $conOut.TextLength; $conOut.SelectionLength = 0; $conOut.SelectionColor = $c
  $conOut.AppendText($line + "`n")
}
function Render-Console {
  $conOut.SuspendLayout(); $conOut.Clear()
  foreach ($l in ($script:ConLog -split "`r?`n")) { if ($l) { Add-ConLine $l } }
  if ($script:Transcript.Count) {
    Add-ConLine ''; Add-ConLine '----- your commands -----'
    foreach ($l in $script:Transcript) { Add-ConLine $l }
  }
  $conOut.ResumeLayout(); $conOut.SelectionStart = $conOut.TextLength; $conOut.ScrollToCaret()
}
function Send-Console {
  $text = $conIn.Text.Trim(); if (-not $text) { return }
  if ($script:State -ne 'running') { [void]$script:Transcript.Add("(server is off: start it first)"); Render-Console; return }
  [void]$script:Hist.Add($text); $script:HistI = $script:Hist.Count; $conIn.Text = ''
  if ($text.StartsWith('/')) { $cmd = $text.Substring(1) } else { $cmd = "say $text" }
  [void]$script:Transcript.Add("> $text")
  while ($script:Transcript.Count -gt 60) { $script:Transcript.RemoveAt(0) }
  Render-Console
  Start-Action 'console' ([Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($cmd)))
}
$conSend.Add_Click({ Send-Console })
$conIn.Add_KeyDown({ param($s, $e)
  if ($e.KeyCode -eq 'Enter') { $e.SuppressKeyPress = $true; Send-Console }
  elseif ($e.KeyCode -eq 'Up' -and $script:HistI -gt 0) { $script:HistI--; $conIn.Text = $script:Hist[$script:HistI]; $conIn.SelectionStart = $conIn.TextLength; $e.SuppressKeyPress = $true }
  elseif ($e.KeyCode -eq 'Down' -and $script:HistI -lt $script:Hist.Count) { $script:HistI++; $conIn.Text = if ($script:HistI -lt $script:Hist.Count) { $script:Hist[$script:HistI] } else { '' }; $e.SuppressKeyPress = $true }
})
$tabLog = New-Tab 'Log'
$log = New-Object Windows.Forms.TextBox; $log.Multiline = $true; $log.ReadOnly = $true; $log.ScrollBars = 'Vertical'; $log.Dock = 'Fill'
$log.Font = Font 'Consolas' 9; $log.BackColor = [Drawing.Color]::FromArgb(248, 248, 248); $tabLog.Controls.Add($log)
function Log($m) { $log.AppendText("$(Get-Date -Format 'HH:mm') $m`r`n") }

$form.Controls.Add($tabs); $form.Controls.Add($auth); $form.Controls.Add($bar); $form.Controls.Add($banner)

$tray = New-Object Windows.Forms.NotifyIcon; $tray.Icon = $Icons.grey; $tray.Text = 'Koine Server'; $tray.Visible = $true
$menu = New-Object Windows.Forms.ContextMenuStrip
$miOpen = $menu.Items.Add('Open'); $miStart = $menu.Items.Add('Start server'); $miStop = $menu.Items.Add('Stop server')
[void]$menu.Items.Add('-')
$miSignin = $menu.Items.Add('Sign in (service principal)...')
$miBoot = New-Object Windows.Forms.ToolStripMenuItem -ArgumentList 'Start monitor with Windows'; [void]$menu.Items.Add($miBoot)
$miExit = $menu.Items.Add('Exit'); $tray.ContextMenuStrip = $menu

$startupLnk = Join-Path ([Environment]::GetFolderPath('Startup')) 'Koine Server Monitor.lnk'
$miBoot.Checked = Test-Path $startupLnk
$miBoot.Add_Click({
  if (Test-Path $startupLnk) { Remove-Item $startupLnk; $miBoot.Checked = $false }
  else {
    $ws = New-Object -ComObject WScript.Shell; $l = $ws.CreateShortcut($startupLnk)
    $l.TargetPath = 'wscript.exe'; $l.WorkingDirectory = $PSScriptRoot
    $l.Arguments = "`"$(Join-Path $PSScriptRoot 'KoineMonitor.vbs')`" -Minimized"
    $l.Save(); $miBoot.Checked = $true
  }
})

$script:QueuedNext = $null; $script:State = 'unknown'; $script:Job = $null; $script:JobName = ''; $script:LastNames = $null; $script:ReallyExit = $false
$script:Stats = Load-Stats; $script:StatsAt = [datetime]::MinValue; $script:Vm = $null; $script:Mc = $null
function Show-Form {
  $form.Show()
  if ($script:WinMax) { $form.WindowState = 'Maximized' } elseif ($form.WindowState -eq 'Minimized') { $form.WindowState = 'Normal' }
  $form.Activate()
}
function Remember-Window {   # called on move/resize/hide; ignores the minimized state
  if ($form.WindowState -eq 'Maximized') { $script:WinMax = $true; $script:WinBounds = $form.RestoreBounds }
  elseif ($form.WindowState -eq 'Normal' -and $form.Visible) { $script:WinMax = $false; $script:WinBounds = $form.Bounds }
}
function Set-Look([string]$color, [string]$head, [string]$tip) {
  $banner.BackColor = switch ($color) { 'green' { $Green } 'amber' { $Amber } 'red' { $Red } default { $Grey } }
  $title.Text = $head; $form.Icon = $Icons[$color]; $tray.Icon = $Icons[$color]
  if ($tip.Length -gt 63) { $tip = $tip.Substring(0, 63) }; $tray.Text = $tip
}
function Set-Buttons {
  $busy = ($script:Job -ne $null) -and ($script:JobName -ne 'stats')
  $btnStart.Enabled = (-not $busy) -and ($script:State -in 'deallocated', 'stopped')
  $btnStop.Enabled = (-not $busy) -and ($script:State -eq 'running')
  $btnBackup.Enabled = (-not $busy) -and ($script:State -eq 'running')
  $miStart.Enabled = $btnStart.Enabled; $miStop.Enabled = $btnStop.Enabled
}
function Set-AuthText {
  if ($script:AuthMode -eq 'sp') { $t = 'Signed in with the koinemc-monitor principal.  Change...' }
  elseif ($script:AuthMode -eq 'az') { $t = 'Signed in with your az login.  Use the service principal...' }
  else { $t = 'Not signed in.  Sign in...' }
  $auth.Text = $t; $i = $t.IndexOf('  ') + 2; $n = $t.Length - $i
  $auth.LinkArea = New-Object Windows.Forms.LinkArea -ArgumentList $i, $n
}

function Update-Tabs {
  $s = $script:Stats; $live = ((Get-Date) - $script:StatsAt).TotalMinutes -lt 10 -and $script:State -eq 'running'
  if ($script:Vm) { Fill-List $lvOver (Get-Overview $script:Vm $script:Mc $s $live) }
  if (-not $s) { return }
  $now = ToUnix (Get-Date)
  $onNames = @(); if ($script:Mc -and $script:Mc.Online) { $onNames = @($script:Mc.Names) }
  $rows = New-Object System.Collections.ArrayList
  foreach ($p in @($s.pl)) {
    if (-not $p) { continue }
    $o = @($s.on | Where-Object { $_ -and $_[0] -eq $p[0] }) | Select-Object -First 1
    if ($live -and $onNames -contains $p[0]) {
      $st = if ($o -and $o[1]) { "online for $(Fmt-Span ($now - [long]$o[1]))" } else { 'online' }
    } else { $st = "last seen $(Fmt-Time (FromUnix $p[1]))" }
    [void]$rows.Add(@($p[0], $st, (Fmt-Span ([double]$p[2] * 60)), $p[3]))
  }
  Fill-List $lvPl $rows
  $hrows = New-Object System.Collections.ArrayList
  foreach ($b in @($s.bt)) {
    if (-not $b) { continue }
    $st = FromUnix $b[0]; $en = if ($b[1] -eq $null) { $null } else { FromUnix $b[1] }
    $endU = if ($b[1] -eq $null) { $now } else { [long]$b[1] }
    $len = $endU - [long]$b[0]
    $stopTxt = if ($b[1] -eq $null) { if ($script:State -eq 'running') { 'running' } else { '?' } } else { $en.ToString('h:mm tt') }
    [void]$hrows.Add(@($st.ToString('ddd MMM d'), $st.ToString('h:mm tt'), $stopTxt, (Fmt-Span $len), $b[2], (@($b[3]) -join ', '), (Fmt-Money ($len / 3600 * $Cfg.PricePerHour))))
  }
  Fill-List $lvHist $hrows
  if ($HaveChart) {
    $series.Points.Clear()
    for ($d = 13; $d -ge 0; $d--) {
      $day = (Get-Date).Date.AddDays(-$d); $dayEnd = $day.AddDays(1); $sec = 0.0
      foreach ($b in @($s.bt)) {
        if (-not $b) { continue }
        $a = FromUnix $b[0]; $z = if ($b[1] -eq $null) { Get-Date } else { FromUnix $b[1] }
        $lo = if ($a -gt $day) { $a } else { $day }; $hi = if ($z -lt $dayEnd) { $z } else { $dayEnd }
        if ($hi -gt $lo) { $sec += ($hi - $lo).TotalSeconds }
      }
      $pi = $series.Points.AddXY($day.ToString('ddd d'), [math]::Round($sec / 3600, 2))
    }
  }
  $sy = $s.sys
  $srv = New-Object System.Collections.ArrayList
  [void]$srv.Add(@('Address', "$($Cfg.Host):$($Cfg.Port)"))
  [void]$srv.Add(@('Azure', "$($Cfg.VmName) in $($Cfg.ResourceGroup), $($Cfg.PricePerHour)/h while running"))
  [void]$srv.Add(@('Minecraft service', "$($s.mc.state), since $(Fmt-Time (FromUnix $s.mc.since))"))
  [void]$srv.Add(@('Mod pack', $s.mc.pack))
  if ($sy) {
    [void]$srv.Add(@('CPU load', "$(@($sy.load) -join ' / ') (1/5/15 min) on $($sy.cpus) cores"))
    if ($sy.mem) { [void]$srv.Add(@('Memory', "$($sy.mem[0]) MB used of $($sy.mem[1]) MB")) }
    if ($sy.disk) { [void]$srv.Add(@('Disk', "$($sy.disk[0]) GB used, $($sy.disk[1]) GB free")) }
    [void]$srv.Add(@('World size', "$($sy.world) MB"))
  }
  $bkTxt = if ($s.bk.last) { "$($s.bk.n) backups, latest $(Fmt-Time (FromUnix $s.bk.last))" } else { "$($s.bk.n) backups" }
  [void]$srv.Add(@('Backups', $bkTxt))
  [void]$srv.Add(@('Idle auto-stop', "after $($s.idle.limit) min with nobody online (checked every 5 min)"))
  [void]$srv.Add(@('Nightly stop', '4:00 AM Eastern'))
  [void]$srv.Add(@('Stats as of', (Fmt-Time (FromUnix $s.t))))
  Fill-List $lvSrv $srv
}

function Refresh-Core {
  try { $vm = Get-VmState }
  catch {
    $m = $_.Exception.Message
    if ($m -eq 'NOCRED') { Set-Look 'red' 'Not set up yet' 'Koine Server: not set up'; Log 'Not signed in: click Sign in and paste the service principal text (see README.md).'; $btnSignin.Visible = $true }
    elseif ($m -like 'SPFAIL*') { Set-Look 'red' 'Sign-in failed' 'Koine Server: sign-in failed'; Log "Saved service principal failed: $($m.Substring(8))"; $btnSignin.Visible = $true }
    else { Set-Look 'red' 'Cannot reach Azure' 'Koine Server: Azure error'; Log $m }
    $script:State = 'unknown'; Set-Buttons; return
  }
  $btnSignin.Visible = $false
  $script:Vm = $vm; $script:State = $vm.Power
  if ($vm.Power -eq 'running') {
    $mc = Get-McStatus; $script:Mc = $mc
    if ($mc.Online) {
      $names = if ($mc.Names.Count) { $mc.Names -join ', ' } else { 'nobody' }
      $idle = Get-IdleStop $script:Stats ([int]$mc.Players)
      $head = "Running - $($mc.Players) online"
      if ($idle) { $head += "  (auto-stop in $(Fmt-Span (($idle - (Get-Date)).TotalSeconds)))" }
      Set-Look 'green' $head "Koine: $($mc.Players) online ($names)"
      $now = @($mc.Names)
      if ($script:LastNames -ne $null) {
        $joined = @($now | Where-Object { $script:LastNames -notcontains $_ })
        if ($joined.Count) { $tray.ShowBalloonTip(4000, 'Koine Server', "$($joined -join ', ') joined", 'Info') }
      }
      $script:LastNames = $now
    } else { Set-Look 'amber' 'VM on, Minecraft starting' 'Koine: Minecraft starting' }
    $age = ((Get-Date) - $script:StatsAt).TotalMinutes
    if (($age -ge 3) -and -not $script:Job) { Start-Action 'stats' }
  } elseif ($vm.Power -in 'starting', 'deallocating', 'stopping') {
    Set-Look 'amber' ((Get-Culture).TextInfo.ToTitleCase($vm.Power) + '...') "Koine: $($vm.Power)"; $script:LastNames = $null
  } else {
    Set-Look 'grey' 'Stopped' 'Koine Server: stopped'; $script:LastNames = $null; $script:Mc = $null
  }
  Set-Buttons
  Update-Tabs
}
function Refresh-Status {
  try { Refresh-Core } catch { Log "error (line $($_.InvocationInfo.ScriptLineNumber)): $($_.Exception.Message)" }
  try { Set-AuthText } catch { }
}

function Start-Action([string]$action, [string]$arg = '') {
  if ($script:Job) {
    if ($action -eq 'console' -and $arg) { $script:Pending.Enqueue(@($action, $arg)) }   # run-command is one at a time per VM
    return
  }
  try { $tok = Get-Token } catch { Refresh-Status; return }
  $script:JobName = $action
  $script:Job = Start-Job -ScriptBlock $ActionScript -ArgumentList $action, $tok, $VmUri, $ApiVer, $arg
  if ($action -notin 'stats', 'console') { Log "$action..." }
  if ($action -eq 'start') { Set-Look 'amber' 'Starting...' 'Koine: starting' }
  if ($action -eq 'stop') { Set-Look 'amber' 'Stopping (saving the world)...' 'Koine: stopping' }
  Set-Buttons
}
function Show-Signin {
  $d = New-Object Windows.Forms.Form; $d.Text = 'Koine Server - sign in'; $d.ClientSize = New-Object Drawing.Size -ArgumentList 460, 250
  $d.FormBorderStyle = 'FixedDialog'; $d.StartPosition = 'CenterParent'; $d.MaximizeBox = $false; $d.MinimizeBox = $false; $d.Font = $form.Font
  $l = New-Object Windows.Forms.Label; $l.SetBounds(12, 10, 436, 40)
  $l.Text = 'Paste the text that the Cloud Shell command printed (the block with appId, password and tenant). It is saved encrypted for your Windows account only.'
  $t = New-Object Windows.Forms.TextBox; $t.Multiline = $true; $t.SetBounds(12, 54, 436, 140); $t.Font = Font 'Consolas' 9
  $ok = New-Object Windows.Forms.Button; $ok.Text = 'Save'; $ok.SetBounds(276, 206, 82, 30)
  $cancel = New-Object Windows.Forms.Button; $cancel.Text = 'Cancel'; $cancel.SetBounds(366, 206, 82, 30); $cancel.DialogResult = 'Cancel'
  $ok.Add_Click({
    try { Save-Sp $t.Text; $d.DialogResult = 'OK'; $d.Close() }
    catch { [Windows.Forms.MessageBox]::Show("That didn't work: $($_.Exception.Message)", 'Koine Server', 'OK', 'Warning') | Out-Null }
  })
  $d.Controls.AddRange(@($l, $t, $ok, $cancel)); $d.CancelButton = $cancel
  if ($d.ShowDialog($form) -eq 'OK') { $btnSignin.Visible = $false; $t.Text = ''; Log 'signed in'; Refresh-Status }
  $d.Dispose()
}
$auth.Add_LinkClicked({ Show-Signin }); $btnSignin.Add_Click({ Show-Signin }); $miSignin.Add_Click({ Show-Form; Show-Signin })
$btnStart.Add_Click({ Start-Action 'start' }); $miStart.Add_Click({ Start-Action 'start' })
$btnStop.Add_Click({
  $n = 0; if ($script:LastNames) { $n = $script:LastNames.Count }
  $q = if ($n) { "$n player(s) are online. Stop the server anyway?" } else { 'Stop the server?' }
  if ([Windows.Forms.MessageBox]::Show($q, 'Koine Server', 'YesNo', 'Question') -eq 'Yes') {
    if ($script:Job -and $script:JobName -eq 'stats') { Stop-Job $script:Job; Remove-Job $script:Job -Force; $script:Job = $null }
    Start-Action 'stop'
  }
})
$miStop.Add_Click({ Show-Form; $btnStop.PerformClick() })
$btnBackup.Add_Click({ Start-Action 'backup' })
$btnRefresh.Add_Click({ $script:StatsAt = [datetime]::MinValue; Refresh-Status })
$btnCopy.Add_Click({ [Windows.Forms.Clipboard]::SetText($Cfg.Host); Log 'address copied' })
$miOpen.Add_Click({ Show-Form }); $tray.Add_DoubleClick({ Show-Form })
$miExit.Add_Click({ $script:ReallyExit = $true; $form.Close() })
$form.Add_FormClosing({ param($s, $e)
  try { Remember-Window; Save-Settings } catch { }
  if (-not $script:ReallyExit -and $e.CloseReason -eq 'UserClosing') { $e.Cancel = $true; $form.Hide(); return }
  $tray.Visible = $false
})

# ---------------------------------------------------------------- zoom (Ctrl +/-, Ctrl+0, Ctrl+wheel, A-/A+ buttons)
$SettingsFile = Join-Path $CredDir 'settings.json'
$script:Zoom = 1.0; $script:ZoomSmall = 1.0; $script:ZoomFull = 1.6; $script:Applied = 0
$script:WinMax = $false; $script:WinBounds = $null
try {
  if (Test-Path $SettingsFile) {
    $st = Get-Content $SettingsFile -Raw | ConvertFrom-Json
    if ($st.zoom) { $script:ZoomSmall = [double]$st.zoom }
    if ($st.zoomSmall) { $script:ZoomSmall = [double]$st.zoomSmall }
    if ($st.zoomFull) { $script:ZoomFull = [double]$st.zoomFull }
    $script:WinMax = [bool]$st.max
    if ($st.w -gt 200 -and $st.h -gt 150) {
      $r = New-Object Drawing.Rectangle -ArgumentList ([int]$st.x), ([int]$st.y), ([int]$st.w), ([int]$st.h)
      $onScreen = $false; foreach ($sc in [Windows.Forms.Screen]::AllScreens) { if ($sc.WorkingArea.IntersectsWith($r)) { $onScreen = $true } }
      if ($onScreen) { $script:WinBounds = $r; $form.StartPosition = 'Manual'; $form.Bounds = $r }
    }
  }
} catch { }
function Save-Settings {
  $o = @{ zoomSmall = $script:ZoomSmall; zoomFull = $script:ZoomFull; max = $script:WinMax }
  if ($script:WinBounds) { $o.x = $script:WinBounds.X; $o.y = $script:WinBounds.Y; $o.w = $script:WinBounds.Width; $o.h = $script:WinBounds.Height }
  try { if (-not (Test-Path $CredDir)) { [void](New-Item -ItemType Directory $CredDir) }; Set-Content $SettingsFile ($o | ConvertTo-Json) } catch { }
}
$form.Add_ResizeEnd({ Remember-Window }); $form.Add_SizeChanged({ Remember-Window })
$script:Scal = New-Object System.Collections.ArrayList
function Register-Scalable($c) {
  $info = @{ C = $c; F = [double]$c.Font.Size; X = $c.Left; Y = $c.Top; W = $c.Width; H = $c.Height; Cols = $null }
  if ($c -is [Windows.Forms.ListView]) { $info.Cols = @($c.Columns | ForEach-Object { $_.Width }) }
  [void]$script:Scal.Add($info)
  $c.Add_MouseWheel({ param($s, $e) if ([Windows.Forms.Control]::ModifierKeys -eq 'Control') { if ($e.Delta -gt 0) { Change-Zoom 0.1 } else { Change-Zoom -0.1 } } })
  foreach ($k in $c.Controls) { Register-Scalable $k }
}
function Fit-LastColumn($lv) {
  if ($lv.Columns.Count -lt 2) { return }
  $used = 0; for ($i = 0; $i -lt $lv.Columns.Count - 1; $i++) { $used += $lv.Columns[$i].Width }
  $w = $lv.ClientSize.Width - $used - 4; if ($w -gt 60) { $lv.Columns[$lv.Columns.Count - 1].Width = $w }
}
# Two zoom levels: one for the default small window, one for fullscreen; in between it blends by window size.
function Get-SizeT {
  $sc = [Windows.Forms.Screen]::FromControl($form).WorkingArea
  $s0 = [math]::Sqrt(600 * 560); $s1 = [math]::Sqrt([double]$sc.Width * $sc.Height)
  $s = [math]::Sqrt([double]$form.ClientSize.Width * $form.ClientSize.Height)
  if ($form.WindowState -eq 'Maximized') { return 1.0 }
  if ($s1 -le $s0) { return 0.0 }
  return [math]::Max(0.0, [math]::Min(1.0, ($s - $s0) / ($s1 - $s0)))
}
function Update-Zoom([switch]$Force) {
  if ($form.WindowState -eq 'Minimized') { return }
  $t = Get-SizeT
  $z = [math]::Round(($script:ZoomSmall + ($script:ZoomFull - $script:ZoomSmall) * $t) * 20) / 20   # steps of 0.05
  if ($Force -or [math]::Abs($z - $script:Applied) -ge 0.049) { Set-Zoom $z }
  $tip.SetToolTip($btnZoomIn, "Text size: small window $([int]($script:ZoomSmall * 100))%, fullscreen $([int]($script:ZoomFull * 100))%, now $([int]($script:Zoom * 100))%")
  $tip.SetToolTip($btnZoomOut, $tip.GetToolTip($btnZoomIn))
}
function Change-Zoom([double]$d) {
  # adjusts whichever end the window is closer to (fullscreen when maximized)
  if ((Get-SizeT) -ge 0.5) { $script:ZoomFull = [math]::Max(0.8, [math]::Min(3.0, $script:ZoomFull + $d)) }
  else { $script:ZoomSmall = [math]::Max(0.8, [math]::Min(3.0, $script:ZoomSmall + $d)) }
  Update-Zoom -Force; Save-Settings
}
function Reset-Zoom { if ((Get-SizeT) -ge 0.5) { $script:ZoomFull = 1.6 } else { $script:ZoomSmall = 1.0 }; Update-Zoom -Force; Save-Settings }
$tip = New-Object Windows.Forms.ToolTip
function Set-Zoom([double]$z) {
  $z = [math]::Max(0.8, [math]::Min(3.0, $z)); $script:Zoom = $z; $script:Applied = $z
  $form.SuspendLayout()
  foreach ($i in $script:Scal) {
    $c = $i.C
    try { $c.Font = New-Object Drawing.Font -ArgumentList $c.Font.FontFamily, ([float]($i.F * $z)), $c.Font.Style } catch { }
    $dock = [string]$c.Dock
    if ($c -eq $form -or $c -is [Windows.Forms.TabPage] -or $dock -eq 'Fill') { }
    elseif ($dock -in 'Top', 'Bottom') { $c.Height = [int]($i.H * $z) }
    elseif ($dock -in 'Left', 'Right') { $c.Width = [int]($i.W * $z) }
    elseif ($c.Parent -is [Windows.Forms.FlowLayoutPanel]) { $c.Width = [int]($i.W * $z); $c.Height = [int]($i.H * $z) }
    else { $c.SetBounds([int]($i.X * $z), [int]($i.Y * $z), [int]($i.W * $z), [int]($i.H * $z)) }
    if ($i.Cols) { for ($k = 0; $k -lt $i.Cols.Count; $k++) { $c.Columns[$k].Width = [int]($i.Cols[$k] * $z) } }
  }
  if ($HaveChart) { try { $area.AxisX.LabelStyle.Font = Font 'Segoe UI' (7.5 * $z); $area.AxisY.LabelStyle.Font = Font 'Segoe UI' (8 * $z); $area.AxisY.TitleFont = Font 'Segoe UI' (8 * $z) } catch { } }
  $form.ResumeLayout()
  try { $conOut.ZoomFactor = 1.0 } catch { }   # undo the console box's own Ctrl+wheel zoom so ours applies once
  foreach ($lv in @($lvOver, $lvSrv)) { Fit-LastColumn $lv }
}
foreach ($c in @($form.Controls)) { Register-Scalable $c }
$form.KeyPreview = $true
$form.Add_KeyDown({ param($s, $e)
  if (-not $e.Control) { return }
  if ($e.KeyCode -in 'Oemplus', 'Add') { Change-Zoom 0.1; $e.SuppressKeyPress = $true }
  elseif ($e.KeyCode -in 'OemMinus', 'Subtract') { Change-Zoom -0.1; $e.SuppressKeyPress = $true }
  elseif ($e.KeyCode -in 'D0', 'NumPad0') { Reset-Zoom; $e.SuppressKeyPress = $true }
})
$btnZoomIn.Add_Click({ Change-Zoom 0.1 }); $btnZoomOut.Add_Click({ Change-Zoom -0.1 })
$form.Add_Resize({ try { Update-Zoom; foreach ($lv in @($lvOver, $lvSrv)) { Fit-LastColumn $lv } } catch { } })

$poll = New-Object Windows.Forms.Timer; $poll.Interval = 30000
$poll.Add_Tick({ Refresh-Status })
$jobTimer = New-Object Windows.Forms.Timer; $jobTimer.Interval = 2000
$jobTimer.Add_Tick({
  try {
    if (-not $script:Job) { return }
    if ($script:JobName -in 'start', 'stop' -and $poll.Interval -ne 10000) { $poll.Interval = 10000 }
    if ($script:Job.State -in 'Completed', 'Failed', 'Stopped') {
      $out = Receive-Job $script:Job -ErrorAction SilentlyContinue -ErrorVariable jerr
      $name = $script:JobName
      Remove-Job $script:Job -Force; $script:Job = $null; $poll.Interval = 30000
      if ($script:Pending.Count) { $nx = $script:Pending.Dequeue(); $script:QueuedNext = $nx }
      if ($jerr) { Log "$name failed: $($jerr[0])" }
      $txt = ($out | Out-String).Trim()
      if ($name -eq 'stats') {
        $i = $txt.IndexOf('{')
        if ($i -ge 0) {
          try { $script:Stats = $txt.Substring($i) | ConvertFrom-Json; $script:StatsAt = Get-Date; Save-Stats $txt.Substring($i) } catch { Log "stats: $($_.Exception.Message)" }
        }
        Update-Tabs; Set-Buttons
      } elseif ($name -eq 'console') {
        $li = $txt.IndexOf('>>LOG')
        if ($li -ge 0) { $script:ConLog = $txt.Substring($li + 5).Trim() }
        $ri = $txt.IndexOf('>>RESP')
        if ($ri -ge 0) {
          $end = if ($li -gt $ri) { $li } else { $txt.Length }
          $resp = $txt.Substring($ri + 6, $end - $ri - 6).Trim()
          if (-not $resp) { $resp = '(done)' }
          foreach ($l in ($resp -split "`r?`n")) { [void]$script:Transcript.Add("  $l") }
        } elseif ($jerr) { [void]$script:Transcript.Add("  (failed: $($jerr[0]))") }
        Render-Console
      } else {
        if ($txt) { Log $txt }
        $script:StatsAt = [datetime]::MinValue
        Refresh-Status
      }
    }
    if (-not $script:Job -and $script:QueuedNext) { $nx = $script:QueuedNext; $script:QueuedNext = $null; Start-Action $nx[0] $nx[1] }
  } catch { Log "error (line $($_.InvocationInfo.ScriptLineNumber)): $($_.Exception.Message)" }
})
$conTimer = New-Object Windows.Forms.Timer; $conTimer.Interval = 15000
$conTimer.Add_Tick({   # live log while the Console tab is open
  try { if ($form.Visible -and $tabs.SelectedTab -eq $tabCon -and $script:State -eq 'running' -and -not $script:Job) { Start-Action 'console' } } catch { }
})
$tabs.Add_SelectedIndexChanged({ if ($tabs.SelectedTab -eq $tabCon) { if ($script:State -eq 'running' -and -not $script:Job) { Start-Action 'console' }; $conIn.Focus() } })
$minuteTimer = New-Object Windows.Forms.Timer; $minuteTimer.Interval = 60000
$minuteTimer.Add_Tick({ try { Update-Tabs } catch { } })   # keeps countdowns current between polls
$form.Add_Shown({ if ($script:WinMax -and -not $Minimized) { $form.WindowState = 'Maximized' }; Update-Zoom -Force; Refresh-Status; $poll.Start(); $jobTimer.Start(); $minuteTimer.Start(); $conTimer.Start() })

if ($Minimized) {
  $form.WindowState = 'Minimized'; $form.ShowInTaskbar = $false
  $form.Add_Shown({ $form.Hide(); $form.ShowInTaskbar = $true })
}
[Windows.Forms.Application]::Run($form)
