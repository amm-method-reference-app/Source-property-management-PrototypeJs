package com.pmui.util;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.PrintWriter;
import java.util.Date;

/** Plain file + console log. Callers must not pass secrets. */
public final class Log {
    private static File file;
    private static boolean quiet;

    private Log() {
    }

    public static synchronized void init(File logFile, boolean quietConsole) {
        file = logFile;
        quiet = quietConsole;
        if (file != null && file.getParentFile() != null) {
            file.getParentFile().mkdirs();
        }
    }

    public static synchronized void write(String level, String source, String msg) {
        String line = Dates.fmtTs(new Date()) + " " + level + " [" + source + "] " + msg;
        if (!quiet) {
            System.out.println(line);
        }
        if (file != null) {
            try {
                PrintWriter w = new PrintWriter(new FileWriter(file, true));
                try {
                    w.println(line);
                } finally {
                    w.close();
                }
            } catch (IOException ignored) {
                // logging must never break the request
            }
        }
    }

    public static void info(String source, String msg) {
        write("INFO", source, msg);
    }

    public static void error(String source, String msg) {
        write("ERROR", source, msg);
    }
}
