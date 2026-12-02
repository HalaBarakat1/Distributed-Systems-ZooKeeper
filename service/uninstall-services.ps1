# Stops and removes the ZooKeeper1..3 Windows services (run as administrator).
param([int[]]$Nodes = @(1, 2, 3))
$ErrorActionPreference = 'Stop'
$prunsrv = Join-Path $PSScriptRoot 'procrun\amd64\prunsrv.exe'
foreach ($i in $Nodes) {
    $name = "ZooKeeper$i"
    if (Get-Service $name -ErrorAction SilentlyContinue) {
        Stop-Service $name -ErrorAction SilentlyContinue
        & $prunsrv "//DS//$name"
        Write-Host "Removed $name"
    }
}
