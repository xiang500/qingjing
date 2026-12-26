[CmdletBinding()]
param(
    [ValidateSet('setup', 'start', 'models')]
    [string]$Action = 'start',
    [string]$Distro,
    [string[]]$Models = @(),
    [switch]$Mesa,
    [switch]$Baseline
)

$ErrorActionPreference = 'Stop'
$arguments = @()
if ($Distro) { $arguments += @('--distribution', $Distro) }
$arguments += @('--cd', $PSScriptRoot, '--exec', 'env')
if ($Mesa) { $arguments += 'QJ_EGL=mesa' }
if ($Baseline) { $arguments += 'QJ_RTV_BASELINE=1' }
switch ($Action) {
    'setup'  { $arguments += @('bash', 'setup.sh') + $Models }
    'models' { $arguments += @('bash', 'models.sh') + $Models }
    'start'  { $arguments += @('bash', 'start.sh') }
}
& wsl.exe @arguments
exit $LASTEXITCODE
