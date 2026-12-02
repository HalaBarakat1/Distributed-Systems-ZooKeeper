"""
Failure scenario used for the report. Starts the 3-node ensemble and two workers as separate
processes, then crashes servers and workers one at a time (TerminateProcess = like kill -9)
and records every console in runs/.

    python demo/failover_demo.py          (from the repository folder, after building zk-client)
"""
import datetime
import os
import socket
import subprocess
import time

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
JAR = os.path.join(ROOT, "zk-client", "target", "zk-client.jar")
ZK = os.path.join(ROOT, "zookeeper")
CP = os.path.join(ZK, "lib", "*") + ";" + os.path.join(ZK, "conf")
OUT = os.path.join(ROOT, "runs")
os.makedirs(OUT, exist_ok=True)

nodes, workers = {}, {}


def now():
    return datetime.datetime.now().strftime("%H:%M:%S.%f")[:-3]


def note(msg):
    line = f"{now()} >>> {msg}"
    print(line, flush=True)
    with open(os.path.join(OUT, "scenario.txt"), "a", encoding="utf-8") as f:
        f.write(line + "\n")
    for w in workers:   # the same marker in the worker consoles
        with open(os.path.join(OUT, f"worker-{w}.txt"), "a", encoding="utf-8") as f:
            f.write(line + "\n")


def start_node(i):
    log = open(os.path.join(OUT, f"node{i}.txt"), "a", encoding="utf-8")
    nodes[i] = subprocess.Popen(
        ["java", f"-Dzookeeper.log.dir={ROOT}\\cluster\\logs", f"-Dzookeeper.log.file=zk{i}.log",
         "-cp", CP, "org.apache.zookeeper.server.quorum.QuorumPeerMain",
         os.path.join(ROOT, "cluster", "conf", f"zoo{i}.cfg")],
        stdout=log, stderr=subprocess.STDOUT)


def kill_node(i):
    nodes[i].kill()
    nodes[i].wait()


def start_worker(name):
    log = open(os.path.join(OUT, f"worker-{name}.txt"), "a", encoding="utf-8")
    workers[name] = subprocess.Popen(["java", "-jar", JAR, f"worker-{name}"],
                                     stdout=log, stderr=subprocess.STDOUT)


def status(tag):
    out = subprocess.run(["java", "-cp", JAR, "org.ds.zk.ClusterStatus"],
                         capture_output=True, text=True).stdout
    text = f"{now()} >>> java -cp zk-client.jar org.ds.zk.ClusterStatus\n{out}"
    with open(os.path.join(OUT, f"{tag}.txt"), "w", encoding="utf-8") as f:
        f.write(text)
    with open(os.path.join(OUT, "scenario.txt"), "a", encoding="utf-8") as f:
        f.write(text + "\n")
    print(text, flush=True)


def mode(port):
    try:
        with socket.create_connection(("localhost", port), 1) as s:
            s.sendall(b"srvr")
            data = s.recv(4096).decode()
        for line in data.splitlines():
            if line.startswith("Mode:"):
                return line[5:].strip()
    except OSError:
        pass
    return None


def ensemble_leader():
    return next(i for i in (1, 2, 3) if mode(2180 + i) == "leader")


def server_of(name):
    with open(os.path.join(OUT, f"worker-{name}.txt"), encoding="utf-8") as f:
        lines = [l for l in f if "server :" in l and "step" in l]
    return int(lines[-1].rsplit(":", 1)[1])


note("starting ZooKeeper nodes 1, 2, 3")
for i in (1, 2, 3):
    start_node(i)
time.sleep(7)
status("01-cluster")

note("starting worker-A and worker-B")
start_worker("A")
time.sleep(2)
start_worker("B")
time.sleep(6)
status("02-workers")

# 1) the server that worker-A is connected to fails
port = server_of("A")
i = port - 2180
note(f"CRASH ZooKeeper node {i} (port {port}), the server worker-A is connected to")
kill_node(i)
time.sleep(9)
status("03-node-crashed")
note(f"restarting ZooKeeper node {i}")
start_node(i)
time.sleep(7)
status("04-node-restarted")

# 2) the leader of the ensemble fails
L = ensemble_leader()
note(f"CRASH ZooKeeper node {L} (port {2180 + L}), the LEADER of the ensemble")
kill_node(L)
time.sleep(9)
status("05-leader-crashed")
note(f"restarting ZooKeeper node {L}")
start_node(L)
time.sleep(7)
status("06-leader-restarted")

# 3) the leading worker (application level) fails
note("CRASH worker-A (the leader of the workers)")
workers["A"].kill()
workers["A"].wait()
time.sleep(10)
status("07-workerA-crashed")
note("restarting worker-A")
start_worker("A")
time.sleep(6)
status("08-workerA-restarted")

# 4) two of three servers fail: no quorum, then one comes back
down = [n for n in (1, 2, 3) if n != ensemble_leader()][:1] + [ensemble_leader()]
note(f"CRASH ZooKeeper nodes {down[0]} and {down[1]}: only 1 of 3 left, no quorum")
for n in down:
    kill_node(n)
time.sleep(10)
status("09-no-quorum")
note(f"restarting ZooKeeper node {down[0]}: 2 of 3, quorum is back")
start_node(down[0])
time.sleep(10)
status("10-quorum-back")
note(f"restarting ZooKeeper node {down[1]}")
start_node(down[1])
time.sleep(7)
status("11-final")

note("end of scenario: stopping workers and nodes")
for p in list(workers.values()) + list(nodes.values()):
    p.kill()
