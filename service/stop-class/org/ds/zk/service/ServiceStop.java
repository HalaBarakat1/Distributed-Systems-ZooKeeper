package org.ds.zk.service;

/**
 * Called by procrun inside the service JVM when the Windows service is stopped.
 * QuorumPeerMain has no stop method, so we end the JVM normally: ZooKeeper's shutdown
 * hook closes the node cleanly. procrun needs a "static void method(String[])".
 */
public final class ServiceStop {
    private ServiceStop() {
    }

    public static void stop(String[] args) {
        System.exit(0);
    }
}
