# Run on the CI host without touching the registry or the service manager.
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/offline/guest/debloat.ps1"
function Assert-True($condition,$why) { if (!$condition) { throw $why } }
function Get-GuestSid { return 'simulated-user' }
function Note($message) { $script:notes += $message }
function Read-Target($t) { return $script:state[$t.Id] }
function Set-Target($t,$state) {
    $script:state[$t.Id] = $state
    if ($script:fail -eq $t.Id) { $script:fail = ''; throw 'simulated write error' }
}
function Read-Dword { throw 'unexpected registry read' }
function Write-Dword { throw 'unexpected registry write' }
function Get-Service { throw 'unexpected service access' }
function Set-Service { throw 'unexpected service access' }
function Start-Service { throw 'unexpected service access' }
function Stop-Service { throw 'unexpected service access' }
$homeDir = [IO.Directory]::CreateDirectory([IO.Path]::Combine([IO.Path]::GetTempPath(),[guid]::NewGuid().ToString())).FullName
$store = Join-Path $homeDir Tuning
$backup = Join-Path $store original.json
$cfg = Join-Path $homeDir debloat.cfg
$notes = @(); $state = @{}; $fail = ''
$targets = @(Get-Targets)
function Get-Targets { return $script:targets }
try {
    foreach ($t in $targets) {
        Assert-True ($t.Flag -in 'TELEMETRY','CORTANA','SUPERFETCH','SEARCH','BACKGROUND','GAMEBAR','TIPS') 'unexpected flag'
        if ($t.Service) {
            Assert-True ($t.Id -in 'DiagTrack','SysMain','WSearch') 'unexpected service'
            $t.Path = $homeDir
            $state[$t.Id] = @{Value=2; Running=$true; Delay=1}
        } else { $state[$t.Id] = @{Value=$null} }
    }
    $Mode = 'Apply'
    'DEFENDER=1','UPDATES=1','ONEDRIVE=1','SEARCH=0' | Set-Content $cfg
    Invoke-Tuning
    Assert-True (!(Test-Path $backup)) 'unexpected changes for unselected options'
    'SEARCH=1','SEARCH=0' | Set-Content $cfg
    try { Invoke-Tuning; throw 'accepted duplicate' } catch { if ($_ -notmatch 'Duplicate flag') { throw } }
    'SUPERFETCH=1','SEARCH=1','TELEMETRY=1','CORTANA=1','TIPS=1','GAMEBAR=1','BACKGROUND=1' | Set-Content $cfg
    $Existing = $true; $fail = 'SysMain'
    try { Invoke-Tuning; throw 'did not simulate failure' } catch { if ($_ -notmatch 'simulated write error') { throw } }
    Assert-True ($state.WSearch.Running -and $state.SysMain.Running -and $state.WSearch.Value -eq 2) 'rollback failed'
    $Mode='Restore'; Invoke-Tuning
    $Mode='Apply'; Invoke-Tuning
    Assert-True ($state.WSearch.Value -eq 4 -and !$state.WSearch.Running -and $null -eq $state.AllowCortana.Value -and $state.GlobalUserDisabled.Value -eq 1) 'existing profile mismatch'
    try { Invoke-Tuning; throw 'backup overwritten' } catch { if ($_ -notmatch 'Backup exists') { throw } }
    $Mode='Verify'; Invoke-Tuning
    $state.WSearch.Value = 3
    try { Invoke-Tuning; throw 'drift not detected' } catch { if ($_ -notmatch 'Mismatch WSearch') { throw } }
    $Mode='Restore'; Invoke-Tuning
    Assert-True ($state.WSearch.Delay -eq 1 -and $state.WSearch.Running -and $null -eq $state.GlobalUserDisabled.Value) 'restore failed'
    $Mode='Apply'; $Existing=$false; Invoke-Tuning
    Assert-True ($state.TurnOffWindowsCopilot.Value -eq 1 -and $state.AllowCortana.Value -eq 0) 'new install options ignored'
    $Mode='Verify'; Invoke-Tuning
    Write-Host 'HyperWin tuning tests passed'
} finally { [IO.Directory]::Delete($homeDir,$true) }
