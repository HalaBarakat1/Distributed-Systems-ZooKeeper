# Installs the services and checks them (run as administrator):
#   1) installs and starts ZooKeeper1..3      2) shows the services and the ensemble state
#   3) crashes the process of ZooKeeper2      4) shows that Windows restarted it by itself
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$jar  = Join-Path $root 'zk-client\target\zk-client.jar'
New-Item -ItemType Directory -Force (Join-Path $root 'runs') | Out-Null
Start-Transcript -Path (Join-Path $root 'runs\service-test.txt') -Force | Out-Null

function Show-Services {
    Get-CimInstance Win32_Service -Filter "Name LIKE 'ZooKeeper%'" |
        Sort-Object Name | Format-Table Name, State, StartMode, ProcessId, DisplayName -AutoSize | Out-String -Width 120
}

Write-Host '>>> powershell -File service\install-services.ps1'
& (Join-Path $PSScriptRoot 'install-services.ps1') -JavaHome $env:JAVA_HOME
Start-Sleep -Seconds 5
Write-Host '>>> Get-CimInstance Win32_Service -Filter "Name LIKE ''ZooKeeper%''"'
Show-Services
Write-Host '>>> java -cp zk-client.jar org.ds.zk.ClusterStatus'
java -cp $jar org.ds.zk.ClusterStatus

$victim = (Get-CimInstance Win32_Service -Filter "Name='ZooKeeper2'").ProcessId
Write-Host ">>> CRASH the process of service ZooKeeper2 (PID $victim)"
Stop-Process -Id $victim -Force
Start-Sleep -Seconds 2
Show-Services
Write-Host '>>> 12 seconds later (recovery action: restart after 5 s)'
Start-Sleep -Seconds 10
Show-Services
Write-Host '>>> java -cp zk-client.jar org.ds.zk.ClusterStatus'
java -cp $jar org.ds.zk.ClusterStatus

Stop-Transcript | Out-Null
