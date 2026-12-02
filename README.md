# Homework 7 - ZooKeeper: a 3-node ensemble as Windows services + a fault-tolerant client

The full report (Arabic) is in [Report.pdf](Report.pdf).

```
cluster/                     3-node ensemble on one machine
  conf/zoo1.cfg .. zoo3.cfg    client ports 2181-2183, peer 2888-2890, election 3888-3890
  data/zk1..zk3/myid           node ids
  start-node.cmd 1|2|3         run one node in the foreground; start-cluster.cmd opens all three
service/                     Windows services with Apache Commons Daemon (procrun)
  install-services.ps1         registers ZooKeeper1..3 (auto start, restart on crash) - run as admin
  uninstall-services.ps1       removes them
  test-services.ps1            install + crash ZooKeeper2 + check Windows restarted it
  stop-class/                  ServiceStop.stop(): called by procrun when a service is stopped
zk-client/                   Java 21 + Maven client (org.apache.zookeeper:zookeeper 3.9.7)
  ZkSession                    one session to the ensemble, retries after ConnectionLoss,
                               new session + rejoin after SessionExpired
  LeaderElection               the lecture's algorithm: ephemeral sequential /election/c_N,
                               smallest = leader, each follower watches its predecessor
  Worker                       does one step per second, saves it in /app/progress/<name>
  ClusterStatus                mode of every node (srvr) + candidates + progress
demo/failover_demo.py        the failure scenario used in the report (kills nodes and workers)
runs/                        the raw console output of every run shown in the report
```

> Keep the project in a folder whose path has no Arabic letters (see Homework 6).

## Setup

The ZooKeeper and procrun binaries are not committed. Download and check them:

```powershell
curl.exe -LO https://dlcdn.apache.org/zookeeper/zookeeper-3.9.7/apache-zookeeper-3.9.7-bin.tar.gz
curl.exe -LO https://dlcdn.apache.org/commons/daemon/binaries/windows/commons-daemon-1.6.1-bin-windows.zip
tar -xzf apache-zookeeper-3.9.7-bin.tar.gz; Rename-Item apache-zookeeper-3.9.7-bin zookeeper
Expand-Archive commons-daemon-1.6.1-bin-windows.zip service\procrun
```

`dataDir` in `cluster/conf/zoo*.cfg` is an absolute path: change it if the project is elsewhere.

## Run

```powershell
cd zk-client; .\mvnw.cmd -q package; cd ..                 # builds zk-client\target\zk-client.jar
cluster\start-cluster.cmd                                    # or install the services (below)
java -cp zk-client\target\zk-client.jar org.ds.zk.ClusterStatus
java -jar zk-client\target\zk-client.jar worker-A            # in two or more terminals
java -jar zk-client\target\zk-client.jar worker-B
```

As Windows services (elevated PowerShell):

```powershell
powershell -ExecutionPolicy Bypass -File .\service\install-services.ps1
Get-Service ZooKeeper*
powershell -ExecutionPolicy Bypass -File .\service\uninstall-services.ps1
```

The whole failure scenario (nodes run as normal processes, ports 2181-2183 must be free):

```powershell
python demo\failover_demo.py
```

## Results

| Case | Expected | Result |
|---|---|---|
| Install as services | 3 auto-start services forming an ensemble | Running: 1 leader, 2 followers |
| Service process crashes | Windows restarts it | ZooKeeper2 restarted with a new PID, node 3 became leader |
| Server used by the client fails | client moves on | reconnected in 707 / 793 ms, same session, no step lost |
| Ensemble leader fails | new leader, service continues | node 3 elected in 210 ms |
| Leading worker crashes | another worker takes over | worker-B leader once the session expired (~6 s) |
| Worker restarts | continues from its saved step | worker-A continued from step 46 as a follower |
| 2 of 3 nodes down (no quorum) | writes wait, nothing lost | step 64 saved after 19.5 s, same session |
