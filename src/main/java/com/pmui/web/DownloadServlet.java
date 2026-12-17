package com.pmui.web;

import com.pmui.sec.AuthSvc;
import com.pmui.sec.Ctx;
import com.pmui.svc.ReportSvc;
import com.pmui.svc.WorkflowSvc;
import com.pmui.util.BizException;
import com.pmui.util.Log;
import com.pmui.util.Params;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Map;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

/** GET /download/doc?id=&amp;t= and /download/report.csv?...&amp;t= (token in query because the browser navigates). */
public class DownloadServlet extends HttpServlet {
    private static final long serialVersionUID = 1L;

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String what = req.getPathInfo() == null ? "" : req.getPathInfo();
        try {
            Ctx c = AuthSvc.resolve(req.getParameter("t"));
            if (c == null) {
                resp.sendError(401, "Session expired");
                return;
            }
            Params p = ApiServlet.paramsOf(req);
            if ("/doc".equals(what)) {
                Object[] d = WorkflowSvc.openDocument(c, p.lng("id", "Document id"));
                File f = (File) d[2];
                String name = (String) d[0];
                resp.setContentType("application/octet-stream");
                resp.setHeader("X-Content-Type-Options", "nosniff");
                resp.setHeader("Content-Disposition", "attachment; filename=\"" + name.replace("\"", "") + "\"");
                resp.setContentLength((int) f.length());
                InputStream in = new FileInputStream(f);
                try {
                    OutputStream out = resp.getOutputStream();
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                    }
                } finally {
                    in.close();
                }
            } else if ("/report.csv".equals(what)) {
                Map<String, Object> rep = ReportSvc.run(c, p);
                resp.setContentType("text/csv");
                resp.setCharacterEncoding("UTF-8");
                resp.setHeader("Content-Disposition", "attachment; filename=\"" + p.str("report", "report").replaceAll("[^A-Z_]", "") + ".csv\"");
                resp.getWriter().write(ReportSvc.toCsv(rep));
            } else {
                resp.sendError(404);
            }
        } catch (BizException e) {
            resp.sendError("FORBIDDEN".equals(e.getCode()) ? 403 : "NOTFOUND".equals(e.getCode()) ? 404 : 400, e.getMessage());
        } catch (Exception e) {
            Log.error("download", e.toString());
            resp.sendError(500, "Download failed");
        }
    }
}
