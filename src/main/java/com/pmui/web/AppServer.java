package com.pmui.web;

import com.pmui.util.Db;
import com.pmui.util.Log;
import java.io.File;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.bio.SocketConnector;
import org.eclipse.jetty.servlet.DefaultServlet;
import org.eclipse.jetty.servlet.ServletContextHandler;
import org.eclipse.jetty.servlet.ServletHolder;

/** Embedded Jetty 7 launcher (blocking SocketConnector: no NIO selector needed) (loopback only by default). Stop with Ctrl+C or scripts/stop.cmd. */
public final class AppServer {
    private final Server server = new Server();

    public AppServer(AppConfig cfg) throws Exception {
        Log.init(new File(cfg.get("log.file", "data/logs/pmui.log")), false);
        Db.init(cfg.dbUrl(), cfg.getInt("db.pool", 6));
        SocketConnector conn = new SocketConnector();
        conn.setHost(cfg.host());
        conn.setPort(cfg.port());
        server.addConnector(conn);
        ServletContextHandler ctx = new ServletContextHandler(ServletContextHandler.NO_SESSIONS);
        ctx.setContextPath("/");
        ctx.setResourceBase(cfg.get("web.root", "webapp"));
        ctx.setMaxFormContentSize(4 * 1024 * 1024);
        ctx.addServlet(new ServletHolder(new ApiServlet()), "/api/*");
        ctx.addServlet(new ServletHolder(new DownloadServlet()), "/download/*");
        ctx.addServlet(new ServletHolder(new UploadServlet()), "/upload");
        ServletHolder def = new ServletHolder(new DefaultServlet());
        def.setInitParameter("dirAllowed", "false");
        def.setInitParameter("useFileMappedBuffer", "false");
        ctx.addServlet(def, "/");
        server.setHandler(ctx);
    }

    public void start() throws Exception {
        server.start();
        Log.info("server", "Started on " + ((SocketConnector) server.getConnectors()[0]).getHost() + ":"
                + ((SocketConnector) server.getConnectors()[0]).getPort() + " with " + Routes.count() + " API actions");
    }

    public int port() {
        return ((SocketConnector) server.getConnectors()[0]).getLocalPort();
    }

    public void stop() throws Exception {
        server.stop();
        Db.close();
        Log.info("server", "Stopped");
    }

    public static void main(String[] args) throws Exception {
        final AppServer s = new AppServer(AppConfig.load());
        Runtime.getRuntime().addShutdownHook(new Thread() {
            public void run() {
                try {
                    s.stop();
                } catch (Exception ignored) {
                    // shutting down
                }
            }
        });
        s.start();
        s.server.join();
    }
}
