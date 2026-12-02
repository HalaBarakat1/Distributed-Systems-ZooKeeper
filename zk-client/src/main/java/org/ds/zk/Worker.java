package org.ds.zk;

import org.apache.zookeeper.CreateMode;
import org.apache.zookeeper.KeeperException;
import org.apache.zookeeper.ZooDefs;

import java.nio.charset.StandardCharsets;

/**
 * A worker of a master-workers application coordinated by ZooKeeper.
 *
 * <p>It joins the leader election, then does its work: one step per second, saving its
 * progress in the znode /app/progress/&lt;name&gt;. Every line shows the step, the role
 * (leader or follower) and the ZooKeeper server it uses now, so a failover is visible.
 *
 * <pre>
 *   java -jar zk-client.jar worker-A                       (uses localhost:2181,2182,2183)
 *   java -jar zk-client.jar worker-B host1:2181,host2:2181,host3:2181
 * </pre>
 */
public class Worker {

    static final String PROGRESS = "/app/progress";
    private static final int SESSION_TIMEOUT_MS = 6000;

    public static void main(String[] args) throws Exception {
        String name = args.length > 0 ? args[0] : "worker-" + ProcessHandle.current().pid();
        String ensemble = args.length > 1 ? args[1] : ZkSession.ENSEMBLE;
        Log.setOwner(name);

        ZkSession session = new ZkSession(ensemble, SESSION_TIMEOUT_MS);
        session.connect();

        LeaderElection election = new LeaderElection(session, name);
        election.start();
        // after a session expiry the ephemeral candidate znode is gone: join the election again
        session.onNewSession(() -> {
            try {
                election.start();
            } catch (Exception e) {
                Log.warn("could not rejoin the election: " + e);
            }
        });

        String myProgress = PROGRESS + "/" + name;
        election.ensurePath(PROGRESS);
        long step = readOrCreate(session, myProgress);
        Log.info("starting work from step " + (step + 1));

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                session.close();   // deletes our ephemeral znode at once
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }));

        while (true) {
            step++;
            byte[] value = Long.toString(step).getBytes(StandardCharsets.UTF_8);
            // setData with version -1 writes an absolute value, so repeating it after a
            // ConnectionLoss is harmless (idempotent)
            session.call("save step " + step, zk -> zk.setData(myProgress, value, -1));
            Log.info(String.format("step %3d saved | %-8s | server :%s",
                    step, election.isLeader() ? "LEADER" : "follower", session.serverPort()));
            Thread.sleep(1000);
        }
    }

    /** Reads the last saved step, so a restarted worker continues where it stopped. */
    private static long readOrCreate(ZkSession session, String path) throws KeeperException, InterruptedException {
        try {
            session.call("create " + path, zk -> zk.create(path, "0".getBytes(StandardCharsets.UTF_8),
                    ZooDefs.Ids.OPEN_ACL_UNSAFE, CreateMode.PERSISTENT));
            return 0;
        } catch (KeeperException.NodeExistsException e) {
            byte[] data = session.call("read " + path, zk -> zk.getData(path, false, null));
            return Long.parseLong(new String(data, StandardCharsets.UTF_8));
        }
    }
}
