@echo off
REM Starts one ZooKeeper node in the foreground:  start-node.cmd 1   (or 2, 3)
if "%~1"=="" ( echo usage: start-node.cmd ^<1^|2^|3^> & exit /b 1 )
set ROOT=%~dp0..
set ZK_HOME=%ROOT%\zookeeper
java "-Dzookeeper.log.dir=%ROOT%\cluster\logs" "-Dzookeeper.log.file=zk%~1.log" ^
     -cp "%ZK_HOME%\lib\*;%ZK_HOME%\conf" ^
     org.apache.zookeeper.server.quorum.QuorumPeerMain "%ROOT%\cluster\conf\zoo%~1.cfg"
