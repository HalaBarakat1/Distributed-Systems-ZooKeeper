package org.ds.zk;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;

/** Small console logger: time, worker name and message on one line. */
final class Log {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss.SSS");
    private static volatile String owner = "main";

    private Log() {
    }

    static void setOwner(String name) {
        owner = name;
    }

    static void info(String message) {
        print("     ", message);
    }

    static void warn(String message) {
        print("WARN ", message);
    }

    private static synchronized void print(String level, String message) {
        System.out.println(LocalTime.now().format(TIME) + " [" + owner + "] " + level + message);
        System.out.flush();
    }
}
