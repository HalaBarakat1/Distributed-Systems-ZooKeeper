@echo off
REM Opens one window per node
for %%i in (1 2 3) do start "ZooKeeper node %%i" cmd /k "%~dp0start-node.cmd" %%i
