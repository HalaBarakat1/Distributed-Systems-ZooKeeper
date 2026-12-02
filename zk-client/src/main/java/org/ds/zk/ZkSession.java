package org.ds.zk;

import org.apache.zookeeper.KeeperException;
import org.apache.zookeeper.WatchedEvent;
import org.apache.zookeeper.Watcher;
import org.apache.zookeeper.ZooKeeper;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One ZooKeeper session to the whole ensemble.
 *
 * <ul>
 *   <li>The connect string lists every server, so when the server we use fails the client
 *       library moves to another one and keeps the same session (and our ephemeral znodes
 *       and watches) as long as it reconnects within the session timeout.</li>
 *   <li>{@link #call} retries an operation that failed with ConnectionLoss once the client
 *       is connected again, so the code that uses it simply continues its work.</li>
 *   <li>If the session expires (the client was cut off for longer than the timeout), a new
 *       session is opened and the registered listeners rebuild their state.</li>
 * </ul>
 */
public class ZkSession implements Watcher, AutoCloseable {

    public static final String ENSEMBLE = "localhost:2181,localhost:2182,localhost:2183";
    // e.g. "remoteserver:localhost/127.0.0.1:2182" or ".../[0:0:0:0:0:0:0:1]:2182": the port is after the last ':'
    private static final Pattern REMOTE = Pattern.compile("remoteserver:\\S+:(\\d+)");

    /** Something that runs one ZooKeeper call. */
    @FunctionalInterface
    public interface ZkCall<T> {
        T run(ZooKeeper zk) throws KeeperException, InterruptedException;
    }

    private final String connectString;
    private final int sessionTimeoutMs;
    private final List<Runnable> newSessionListeners = new CopyOnWriteArrayList<>();
    private final Object monitor = new Object();

    private volatile ZooKeeper zk;
    private volatile boolean connected;
    private volatile boolean closing;
    private volatile long disconnectedAt;

    public ZkSession(String connectString, int sessionTimeoutMs) {
        this.connectString = connectString;
        this.sessionTimeoutMs = sessionTimeoutMs;
    }

    /** Opens the session and waits until it is connected to one of the servers. */
    public void connect() throws IOException, InterruptedException {
        Log.info("connecting to ensemble " + connectString);
        zk = new ZooKeeper(connectString, sessionTimeoutMs, this);
        awaitConnected();
        Log.info(String.format("session 0x%x opened on server :%s (timeout %d ms)",
                zk.getSessionId(), serverPort(), zk.getSessionTimeout()));
    }

    /** Called again whenever a new session replaces an expired one. */
    public void onNewSession(Runnable listener) {
        newSessionListeners.add(listener);
    }

    public ZooKeeper zk() {
        return zk;
    }

    /** Port of the server this client is talking to now, e.g. "2182", or "-" while disconnected. */
    public String serverPort() {
        ZooKeeper current = zk;
        if (current == null || !connected) {
            return "-";
        }
        Matcher m = REMOTE.matcher(current.toString());
        return m.find() ? m.group(1) : "?";
    }

    /** Connection state events (node events go to their own watchers). */
    @Override
    public void process(WatchedEvent event) {
        if (event.getType() != Event.EventType.None) {
            return;
        }
        switch (event.getState()) {
            case SyncConnected -> {
                boolean wasDisconnected = disconnectedAt != 0;
                connected = true;
                if (wasDisconnected) {
                    long ms = System.currentTimeMillis() - disconnectedAt;
                    Log.info(String.format("RECONNECTED to server :%s after %d ms, same session 0x%x",
                            serverPort(), ms, zk.getSessionId()));
                }
                disconnectedAt = 0;
                synchronized (monitor) {
                    monitor.notifyAll();
                }
            }
            case Disconnected -> {
                connected = false;
                if (!closing) {
                    disconnectedAt = System.currentTimeMillis();
                    Log.warn("DISCONNECTED: lost the server, the client library is trying the other servers...");
                }
            }
            case Expired -> {
                connected = false;
                Log.warn("SESSION EXPIRED: our ephemeral znodes were deleted, opening a new session");
                Thread.ofPlatform().name("zk-reopen").start(this::reopen);
            }
            default -> {
                // AuthFailed, Closed, ... nothing to do here
            }
        }
    }

    /**
     * Runs a ZooKeeper call and, if the connection is lost in the middle, waits for the client
     * to reconnect to another server and runs it again. Use it for calls that are safe to repeat.
     */
    public <T> T call(String what, ZkCall<T> call) throws KeeperException, InterruptedException {
        while (true) {
            try {
                return call.run(zk);
            } catch (KeeperException.ConnectionLossException e) {
                Log.warn("'" + what + "' failed with ConnectionLoss, waiting to reconnect then retrying");
                awaitConnected();
            } catch (KeeperException.SessionExpiredException e) {
                Log.warn("'" + what + "' failed with SessionExpired, retrying on the new session");
                awaitConnected();
            }
        }
    }

    /** Blocks while the client is not connected to any server. */
    public void awaitConnected() throws InterruptedException {
        synchronized (monitor) {
            while (!connected) {
                monitor.wait(500);
            }
        }
    }

    private void reopen() {
        try {
            ZooKeeper old = zk;
            zk = new ZooKeeper(connectString, sessionTimeoutMs, this);
            old.close();
            awaitConnected();
            Log.info(String.format("new session 0x%x opened on server :%s", zk.getSessionId(), serverPort()));
            newSessionListeners.forEach(Runnable::run);
        } catch (Exception e) {
            Log.warn("could not open a new session: " + e);
        }
    }

    @Override
    public void close() throws InterruptedException {
        closing = true;
        if (zk != null) {
            zk.close();
        }
    }
}
