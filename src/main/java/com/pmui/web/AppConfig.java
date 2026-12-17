package com.pmui.web;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.Properties;

/** Bootstrap settings from config/app.properties (path overridable with -Dpmui.config=...). */
public final class AppConfig {
    private final Properties p = new Properties();

    public AppConfig(File f) throws IOException {
        if (!f.isFile()) {
            throw new IOException("Config file not found: " + f.getPath() + " (copy config/app.properties.template)");
        }
        FileInputStream in = new FileInputStream(f);
        try {
            p.load(in);
        } finally {
            in.close();
        }
    }

    public static AppConfig load() throws IOException {
        return new AppConfig(new File(System.getProperty("pmui.config", "config/app.properties")));
    }

    public String get(String k, String d) {
        String v = p.getProperty(k);
        return v == null || v.trim().length() == 0 ? d : v.trim();
    }

    public int getInt(String k, int d) {
        try {
            return Integer.parseInt(get(k, String.valueOf(d)));
        } catch (NumberFormatException e) {
            return d;
        }
    }

    public String dbUrl() {
        return get("db.url", "jdbc:hsqldb:file:data/pmui-demo/pmui;shutdown=true");
    }

    public String host() {
        return get("http.host", "127.0.0.1");
    }

    public int port() {
        return getInt("http.port", 8041);
    }
}
