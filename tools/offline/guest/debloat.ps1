# Windows PowerShell 5.1. Only the fixed targets below may be changed or restored.
[CmdletBinding()]
param([ValidateSet('Plan','Apply','Verify','Restore')][string]$Mode = 'Plan', [switch]$Existing)
$ErrorActionPreference = 'Stop'
$homeDir = 'C:\HyperWin'
$store = "$homeDir\Tuning"
$backup = "$store\original.json"
$log = "$store\status.log"

function Get-Selection($lines) {
    $selection = @{}
    foreach ($line in $lines) {
        if (-not $line.Trim()) { continue }
        if ($line -cnotmatch '^([A-Z]+)=([01])$') { throw 'Malformed debloat.cfg' }
        $name = $Matches[1]
        if ($selection.ContainsKey($name)) { throw "Duplicate flag: $name" }
        $selection[$name] = $Matches[2] -eq '1'
    }
    return $selection
}

function Get-Targets {
    # Do not interpret registry paths, service names or commands from the config/backup.
    $user = 'HKCU:\Software\Microsoft\Windows\CurrentVersion'
    $policy = 'HKLM:\SOFTWARE\Policies\Microsoft\Windows'
    $tips = "$user\ContentDeliveryManager"
    foreach ($pair in @('SEARCH:WSearch','SUPERFETCH:SysMain','TELEMETRY:DiagTrack')) {
        $flag,$name = $pair.Split(':')
        [pscustomobject]@{ Flag=$flag; Id=$name; Service=$true; Path="HKLM:\SYSTEM\CurrentControlSet\Services\$name"; Value=4 }
    }
    function Setting($flag,$path,$name,$value) {
        [pscustomobject]@{ Flag=$flag; Id=$name; Service=$false; Path=$path; Value=$value }
    }
    Setting CORTANA "$policy\Windows Search" AllowCortana 0
    Setting CORTANA "$policy\WindowsCopilot" TurnOffWindowsCopilot 1
    Setting BACKGROUND "$user\BackgroundAccessApplications" GlobalUserDisabled 1
    Setting GAMEBAR "$user\GameDVR" AppCaptureEnabled 0
    Setting GAMEBAR 'HKCU:\System\GameConfigStore' GameDVR_Enabled 0
    foreach ($name in 'SubscribedContent-338389Enabled','SubscribedContent-310093Enabled','SubscribedContent-338388Enabled','SilentInstalledAppsEnabled','SystemPaneSuggestionsEnabled') {
        Setting TIPS $tips $name 0
    }
}

function Read-Dword($path,$name) {
    if (-not (Test-Path -LiteralPath $path)) { return $null }
    $key = Get-Item -LiteralPath $path
    if ($key.GetValueNames() -notcontains $name) { return $null }
    if ($key.GetValueKind($name) -ne 'DWord') { throw "Unexpected type: $name" }
    return $key.GetValue($name)
}

function Write-Dword($path,$name,$value) {
    if ($null -eq $value) {
        if ($null -ne (Read-Dword $path $name)) { Remove-ItemProperty -LiteralPath $path -Name $name }
    } else {
        if (-not (Test-Path -LiteralPath $path)) { New-Item -Path $path -Force | Out-Null }
        New-ItemProperty -LiteralPath $path -Name $name -Value ([int]$value) -PropertyType DWord -Force | Out-Null
    }
}

function Read-Target($t) {
    if ($t.Service) {
        $svc = Get-Service -Name $t.Id -ErrorAction Stop
        $start = Read-Dword $t.Path Start
        if ($start -notin 2,3,4 -or $svc.Status -notin 'Running','Stopped') { throw "Service not ready: $($t.Id)" }
        return @{Value=$start; Running=($svc.Status -eq 'Running'); Delay=(Read-Dword $t.Path DelayedAutoStart)}
    }
    return @{Value=(Read-Dword $t.Path $t.Id)}
}

function Set-Target($t,$state) {
    if (-not $t.Service) { Write-Dword $t.Path $t.Id $state.Value; return }
    $type = switch ($state.Value) { 2 {'Automatic'} 3 {'Manual'} 4 {'Disabled'} default {throw 'Invalid startup mode'} }
    $svc = Get-Service -Name $t.Id
    if (!$state.Running -and $svc.Status -ne 'Stopped') {
        Stop-Service -Name $t.Id -ErrorAction Stop
        $svc.WaitForStatus('Stopped',[TimeSpan]::FromSeconds(15))
    }
    Set-Service -Name $t.Id -StartupType $type
    if ($state.Value -eq 2 -and $state.Delay -eq 1) {
        & "$env:SystemRoot\System32\sc.exe" config $t.Id start= delayed-auto | Out-Null
        if ($LASTEXITCODE) { throw "Cannot restore delayed startup for $($t.Id)" }
    }
    Write-Dword $t.Path DelayedAutoStart $state.Delay
    if ($state.Running) {
        Start-Service -Name $t.Id
        $svc.WaitForStatus('Running',[TimeSpan]::FromSeconds(15))
    }
}

function Test-State($t,$state) {
    $actual = Read-Target $t
    return ($actual.Value -eq $state.Value -and (!$t.Service -or
        ($actual.Running -eq $state.Running -and $actual.Delay -eq $state.Delay)))
}

function Note($message) {
    $line = "$(Get-Date -Format s) $Mode $message"
    Write-Host $line
    Add-Content -LiteralPath $log -Value $line -Encoding UTF8
}

function Get-GuestSid {
    if (!(Test-Path "$homeDir\hwagent.exe") -or !(Test-Path "$homeDir\gpu\hwmanager.exe")) { throw 'Not a HyperWin guest' }
    $who = [Security.Principal.WindowsIdentity]::GetCurrent()
    if ($who.IsSystem -or !([Security.Principal.WindowsPrincipal]::new($who)).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) { throw 'Run as the signed-in Windows administrator' }
    if (Test-Path "$homeDir\gpu\gamemode.on") { throw 'Exit HyperWin game mode first' }
    return $who.User.Value
}

function Invoke-Tuning {
    $sid = Get-GuestSid
    if (!(Test-Path $store)) { New-Item -ItemType Directory -Path $store | Out-Null }
    Note 'begin; Defender, Windows Update, OneDrive and visual effects unchanged'
    $all = @(Get-Targets)
    if ($Mode -in 'Plan','Apply') {
        $flags = Get-Selection (Get-Content -LiteralPath (Join-Path $homeDir 'debloat.cfg'))
        if ($Existing) { $flags['CORTANA'] = $false }
        $targets = @($all | Where-Object { $flags[$_.Flag] })
        if (!$targets.Count) { Note 'No selected supported settings'; return }
        $items = @()
        foreach ($t in $targets) {
            if ($t.Service -and !(Test-Path $t.Path)) { Note "absent $($t.Id)"; continue }
            $old = Read-Target $t
            if ($t.Service -and $old.Value -eq 4 -and $old.Running) { throw "Cannot safely restore $($t.Id)" }
            $items += @{Id=$t.Id; Before=$old}
            Note "plan $($t.Id) $($old.Value) -> $($t.Value)"
        }
        if ($Mode -eq 'Plan' -or !$items.Count) { return }
        if (Test-Path $backup) { throw 'Backup exists. Use Verify or Restore; refusing to replace original state.' }
        # Keep the matching restore command next to the snapshot, independent of shared drives.
        $restoreScript = Join-Path $store 'debloat.ps1'
        if ($PSCommandPath -and $PSCommandPath -ne $restoreScript) {
            Copy-Item -LiteralPath $PSCommandPath -Destination $restoreScript -Force
        }
        $json = @{Sid=$sid; Items=$items} | ConvertTo-Json -Depth 5
        $json | Set-Content -LiteralPath "$backup.tmp" -Encoding UTF8
        [IO.File]::Move("$backup.tmp",$backup)
    }
    $snapshot = Get-Content -Raw -LiteralPath $backup | ConvertFrom-Json
    if ($snapshot.Sid -ne $sid -or !$snapshot.Items.Count) { throw 'Wrong Windows account or invalid backup' }
    $changes = foreach ($entry in $snapshot.Items) {
        $t = $all | Where-Object { $_.Id -eq $entry.Id }
        if (!$t -or $null -eq $entry.Before) { throw 'Unknown setting in backup' }
        $desired = @{Value=$t.Value; Running=$false; Delay=$entry.Before.Delay}
        [pscustomobject]@{Target=$t; Old=$entry.Before; New=$desired}
    }
    $touched = @()
    try {
        foreach ($change in $changes) {
            $t = $change.Target
            $want = $change.New
            if ($Mode -eq 'Restore') { $want = $change.Old }
            if (!(Test-State $t $want)) {
                if ($Mode -eq 'Verify') { throw "Mismatch $($t.Id)" }
                $touched = @($change) + $touched
                Set-Target $t $want
                if (!(Test-State $t $want)) { throw "Readback failed: $($t.Id)" }
            }
            Note "verified $($t.Id)=$($want.Value)"
        }
        if ($Mode -eq 'Restore') { Move-Item -LiteralPath $backup -Destination "$backup.restored-$(Get-Date -Format yyyyMMdd-HHmmss-fffffff)" }
        Note 'SUCCESS'
    } catch {
        if ($Mode -eq 'Apply') {
            foreach ($change in $touched) {
                try {
                    Set-Target $change.Target $change.Old
                    if (!(Test-State $change.Target $change.Old)) { throw 'readback mismatch' }
                } catch { Write-Warning "Rollback failed: $($change.Target.Id) $_" }
            }
        }
        throw
    }
}

if ($MyInvocation.InvocationName -eq '.') { return }
try { Invoke-Tuning } catch {
    if (Test-Path $store) { Note "FAILED $_" } else { Write-Warning "$_" }
    exit 1
}
