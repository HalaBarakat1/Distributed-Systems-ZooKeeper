package org.ds.zk;

import org.apache.zookeeper.CreateMode;
import org.apache.zookeeper.KeeperException;
import org.apache.zookeeper.WatchedEvent;
import org.apache.zookeeper.Watcher;
import org.apache.zookeeper.ZooDefs;
import org.apache.zookeeper.data.Stat;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * Leader election from the lecture:
 * <ol>
 *   <li>every worker creates an EPHEMERAL_SEQUENTIAL znode /election/c_N;</li>
 *   <li>the worker with the smallest N is the leader;</li>
 *   <li>every other worker watches only the znode just before its own (no herd effect),
 *       and runs the election again when that znode is deleted.</li>
 * </ol>
 * The znode is ephemeral, so it disappears when its worker dies or its session expires.
 */
public class LeaderElection implements Watcher {

    static final String ELECTION = "/election";
    private static final String PREFIX = "c_";

    private final ZkSession session;
    private final String workerName;
    private volatile String myZnode;      // e.g. c_0000000003
    private volatile boolean leader;
    private volatile String token;        // written as the znode data to recognise our znode

    public LeaderElection(ZkSession session, String workerName) {
        this.session = session;
        this.workerName = workerName;
    }

    public boolean isLeader() {
        return leader;
    }

    public String myZnode() {
        return myZnode;
    }

    /** Volunteers and runs the first election; called again after a session expiry. */
    public synchronized void start() throws KeeperException, InterruptedException {
        ensurePath(ELECTION);
        volunteer();
        electLeader();
    }

    private void volunteer() throws KeeperException, InterruptedException {
        token = workerName + "/" + UUID.randomUUID();
        byte[] data = token.getBytes(StandardCharsets.UTF_8);
        try {
            String path = session.zk().create(ELECTION + "/" + PREFIX, data,
                    ZooDefs.Ids.OPEN_ACL_UNSAFE, CreateMode.EPHEMERAL_SEQUENTIAL);
            myZnode = path.substring(ELECTION.length() + 1);
        } catch (KeeperException.ConnectionLossException e) {
            // the create may have reached the ensemble before the connection broke:
            // look for our token before creating a second candidate znode
            session.awaitConnected();
            myZnode = findMyZnode();
            if (myZnode == null) {
                volunteer();
                return;
            }
        }
        Log.info("volunteered as " + ELECTION + "/" + myZnode);
    }

    private String findMyZnode() throws KeeperException, InterruptedException {
        for (String child : session.call("list candidates", zk -> zk.getChildren(ELECTION, false))) {
            try {
                byte[] d = session.call("read candidate", zk -> zk.getData(ELECTION + "/" + child, false, null));
                if (token.equals(new String(d, StandardCharsets.UTF_8))) {
                    return child;
                }
            } catch (KeeperException.NoNodeException ignored) {
                // that candidate left meanwhile
            }
        }
        return null;
    }

    /** Steps 2 and 3 of the lecture's algorithm. */
    private void electLeader() throws KeeperException, InterruptedException {
        while (true) {
            List<String> children = session.call("list candidates", zk -> zk.getChildren(ELECTION, false));
            Collections.sort(children);
            int index = children.indexOf(myZnode);
            if (index < 0) {
                // our znode is gone (session expired): volunteer again
                volunteer();
                continue;
            }
            if (index == 0) {
                if (!leader) {
                    Log.info("*** I am the LEADER (" + myZnode + " is the smallest of " + children + ")");
                }
                leader = true;
                return;
            }
            leader = false;
            String predecessor = children.get(index - 1);
            Stat stat = session.call("watch predecessor",
                    zk -> zk.exists(ELECTION + "/" + predecessor, this));
            if (stat != null) {
                Log.info("I am a FOLLOWER, watching my predecessor " + predecessor
                        + " (candidates " + children + ")");
                return;
            }
            // the predecessor vanished between getChildren and exists: elect again
        }
    }

    /** The watched predecessor was deleted: its worker died, so check who leads now. */
    @Override
    public void process(WatchedEvent event) {
        if (event.getType() == Event.EventType.NodeDeleted) {
            Log.info("predecessor " + event.getPath() + " was deleted -> re-electing");
            try {
                synchronized (this) {
                    electLeader();
                }
            } catch (Exception e) {
                Log.warn("re-election failed: " + e);
            }
        }
    }

    /** Creates a persistent znode (and its parents) if it does not exist yet. */
    void ensurePath(String path) throws KeeperException, InterruptedException {
        StringBuilder current = new StringBuilder();
        for (String part : path.substring(1).split("/")) {
            current.append('/').append(part);
            String p = current.toString();
            try {
                session.call("create " + p, zk -> zk.create(p, new byte[0],
                        ZooDefs.Ids.OPEN_ACL_UNSAFE, CreateMode.PERSISTENT));
            } catch (KeeperException.NodeExistsException ignored) {
                // already there (maybe created by our retried call)
            }
        }
    }
}
