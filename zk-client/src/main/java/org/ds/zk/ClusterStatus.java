package org.ds.zk;

import org.apache.zookeeper.ZooKeeper;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Prints the state of every server (with the four-letter word "srvr") and, when the
 * ensemble has a quorum, the znodes of the application.
 *
 * <pre>  java -cp zk-client.jar org.ds.zk.ClusterStatus</pre>
 */
public class ClusterStatus {

    public static void main(String[] args) throws Exception {
        String ensemble = args.length > 0 ? args[0] : ZkSession.ENSEMBLE;
        System.out.println("server           mode        zxid          znodes  connections");
        for (String server : ensemble.split(",")) {
            String[] hp = server.split(":");
            System.out.println(describe(hp[0], Integer.parseInt(hp[1])));
        }
        printZnodes(ensemble);
    }

    private static String describe(String host, int port) {
        String mode = "DOWN", zxid = "-", nodes = "-", connections = "-";
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(host, port), 1000);
            s.setSoTimeout(2000);
            OutputStream out = s.getOutputStream();
            out.write("srvr".getBytes(StandardCharsets.US_ASCII));
            out.flush();
            BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.US_ASCII));
            String line;
            while ((line = in.readLine()) != null) {
                if (line.startsWith("Mode:")) mode = line.substring(5).trim();
                else if (line.startsWith("Zxid:")) zxid = line.substring(5).trim();
                else if (line.startsWith("Node count:")) nodes = line.substring(11).trim();
                else if (line.startsWith("Connections:")) connections = line.substring(12).trim();
                else if (line.contains("not currently serving")) mode = "NO QUORUM";
            }
        } catch (Exception e) {
            // nothing listens on that port
        }
        return String.format("%-16s %-11s %-13s %-7s %s", host + ":" + port, mode, zxid, nodes, connections);
    }

    private static void printZnodes(String ensemble) throws Exception {
        CountDownLatch connected = new CountDownLatch(1);
        ZooKeeper zk = new ZooKeeper(ensemble, 4000, e -> {
            if (e.getState() == org.apache.zookeeper.Watcher.Event.KeeperState.SyncConnected) connected.countDown();
        });
        try {
            if (!connected.await(5, TimeUnit.SECONDS)) {
                System.out.println("\n(no quorum: the znodes cannot be read)");
                return;
            }
            System.out.println();
            if (zk.exists(LeaderElection.ELECTION, false) != null) {
                List<String> candidates = zk.getChildren(LeaderElection.ELECTION, false);
                Collections.sort(candidates);
                for (int i = 0; i < candidates.size(); i++) {
                    String c = candidates.get(i);
                    byte[] d = zk.getData(LeaderElection.ELECTION + "/" + c, false, null);
                    String owner = new String(d, StandardCharsets.UTF_8).split("/")[0];
                    System.out.printf("%s/%s  %-9s %s%n", LeaderElection.ELECTION, c, owner, i == 0 ? "<- leader" : "");
                }
            }
            if (zk.exists(Worker.PROGRESS, false) != null) {
                List<String> workers = zk.getChildren(Worker.PROGRESS, false);
                Collections.sort(workers);
                for (String w : workers) {
                    byte[] d = zk.getData(Worker.PROGRESS + "/" + w, false, null);
                    System.out.printf("%s/%s = %s%n", Worker.PROGRESS, w, new String(d, StandardCharsets.UTF_8));
                }
            }
        } finally {
            zk.close();
        }
    }
}
