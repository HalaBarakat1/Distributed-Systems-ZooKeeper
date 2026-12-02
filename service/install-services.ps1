# Registers the three ZooKeeper nodes as Windows services (ZooKeeper1..3) with Apache procrun.
# Run it once from an elevated PowerShell (Run as administrator):
#   powershell -ExecutionPolicy Bypass -File .\service\install-services.ps1
# The services start automatically with Windows; manage them with services.msc or
#   Start-Service ZooKeeper1   Stop-Service ZooKeeper1   Get-Service ZooKeeper*

param(
    [string]$JavaHome = $env:JAVA_HOME,
    [int[]]$Nodes = @(1, 2, 3)
)
$ErrorActionPreference = 'Stop'

$admin = ([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole(
    [Security.Principal.WindowsBuiltInRole]::Administrator)
if (-not $admin) { throw 'Run this script from an elevated PowerShell (Run as administrator).' }

if (-not $JavaHome) {
    # fall back to the java.exe on the PATH
    $JavaHome = Split-Path -Parent (Split-Path -Parent (Get-Command java.exe).Source)
}
$jvm = Join-Path $JavaHome 'bin\server\jvm.dll'
if (-not (Test-Path $jvm)) { throw "jvm.dll not found: $jvm (pass -JavaHome <JDK folder>)" }

$root    = Split-Path -Parent $PSScriptRoot
$zkHome  = Join-Path $root 'zookeeper'
$prunsrv = Join-Path $PSScriptRoot 'procrun\amd64\prunsrv.exe'
$logs    = Join-Path $root 'cluster\logs'
New-Item -ItemType Directory -Force $logs | Out-Null

# procrun does not expand "lib\*", so the jars are listed one by one
$jars = (Get-ChildItem (Join-Path $zkHome 'lib\*.jar') | ForEach-Object FullName) -join ';'
$classpath = "$jars;$(Join-Path $PSScriptRoot 'zk-service-stop.jar');$(Join-Path $zkHome 'conf')"

foreach ($i in $Nodes) {
    $name = "ZooKeeper$i"
    $cfg  = Join-Path $root "cluster\conf\zoo$i.cfg"
    Write-Host "Installing $name ($cfg)"
    & $prunsrv "//IS//$name" `
        --DisplayName="Apache ZooKeeper node $i" `
        --Description="ZooKeeper 3.9.7 ensemble node $i (client port 218$i)" `
        --Startup=auto `
        --Jvm="$jvm" `
        --Classpath="$classpath" `
        ++JvmOptions="-Dzookeeper.log.dir=$logs" `
        ++JvmOptions="-Dzookeeper.log.file=zk$i.log" `
        ++JvmOptions="-XX:+HeapDumpOnOutOfMemoryError" `
        --JvmMs=128 --JvmMx=512 `
        --StartMode=jvm `
        --StartClass=org.apache.zookeeper.server.quorum.QuorumPeerMain `
        --StartParams="$cfg" `
        --StopMode=jvm `
        --StopClass=org.ds.zk.service.ServiceStop `
        --StopMethod=stop `
        --StopTimeout=15 `
        --LogPath="$logs" `
        --LogPrefix="procrun-zk$i" `
        --StdOutput=auto `
        --StdError=auto
    if ($LASTEXITCODE -ne 0) { throw "prunsrv failed for $name (exit $LASTEXITCODE)" }
    # restart the service automatically if the process crashes (after 5 s, 3 times, reset after 1 day)
    sc.exe failure $name reset= 86400 actions= restart/5000/restart/5000/restart/5000 | Out-Null
}

foreach ($i in $Nodes) { Start-Service "ZooKeeper$i" }
Start-Sleep -Seconds 5
Get-Service ZooKeeper* | Format-Table Name, Status, StartType, DisplayName -AutoSize
