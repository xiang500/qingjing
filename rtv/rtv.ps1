[CmdletBinding()]
param(
    [ValidateSet('setup', 'start', 'models')]
    [string]$Action = 'start',
    [string]$Distro,
    [string[]]$Models = @(),
    [switch]$Mesa
)

$ErrorActionPreference = 'Stop'
$arguments = @()
if ($Distro) { $arguments += @('--distribution', $Distro) }
$arguments += @('--cd', $PSScriptRoot, '--exec', 'env')
if ($Mesa) { $arguments += 'QJ_EGL=mesa' }
switch ($Action) {
    'setup'  { $arguments += @('bash', 'setup.sh') + $Models }
    'models' { $arguments += @('bash', 'models.sh') + $Models }
    'start'  { $arguments += @('bash', 'start.sh') }
}
& wsl.exe @arguments
exit $LASTEXITCODE
