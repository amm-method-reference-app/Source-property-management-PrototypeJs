package com.pmui.web;

import com.pmui.sec.AuthSvc;
import com.pmui.sec.Ctx;
import com.pmui.svc.AdminSvc;
import com.pmui.util.BizException;
import com.pmui.util.Json;
import com.pmui.util.Log;
import com.pmui.util.Params;
import java.io.IOException;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

/** POST /api/&lt;action&gt;. Session token travels in the X-Session header (not a cookie, so no CSRF surface). */
public class ApiServlet extends HttpServlet {
    private static final long serialVersionUID = 1L;

    static void write(HttpServletResponse resp, int status, Map<String, Object> body) throws IOException {
        resp.setStatus(status);
        resp.setContentType("application/json");
        resp.setCharacterEncoding("UTF-8");
        resp.setHeader("Cache-Control", "no-store");
        resp.getWriter().write(Json.write(body));
    }

    static Map<String, Object> fail(String code, String msg) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("ok", Boolean.FALSE);
        m.put("code", code);
        m.put("message", msg);
        return m;
    }

    static Params paramsOf(HttpServletRequest req) {
        Map<String, String> m = new HashMap<String, String>();
        Enumeration<?> names = req.getParameterNames();
        while (names.hasMoreElements()) {
            String n = (String) names.nextElement();
            m.put(n, req.getParameter(n));
        }
        return new Params(m);
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        req.setCharacterEncoding("UTF-8");
        String action = req.getPathInfo() == null ? "" : req.getPathInfo().substring(1);
        Ctx ctx = null;
        try {
            Params p = paramsOf(req);
            Map<String, Object> ok = new LinkedHashMap<String, Object>();
            ok.put("ok", Boolean.TRUE);
            if ("auth.login".equals(action)) {
                ok.put("data", AuthSvc.login(p.str("username"), p.str("password")));
                write(resp, 200, ok);
                return;
            }
            if ("system.ping".equals(action)) {
                ok.put("data", "pong");
                write(resp, 200, ok);
                return;
            }
            Handler h = Routes.get(action);
            if (h == null) {
                write(resp, 404, fail("NOTFOUND", "Unknown action"));
                return;
            }
            ctx = AuthSvc.resolve(req.getHeader("X-Session"));
            if (ctx == null) {
                write(resp, 401, fail("SESSION", "Session expired or not signed in"));
                return;
            }
            ok.put("data", h.handle(ctx, p));
            write(resp, 200, ok);
        } catch (BizException e) {
            int st = "FORBIDDEN".equals(e.getCode()) ? 403 : "NOTFOUND".equals(e.getCode()) ? 404
                    : "CONFLICT".equals(e.getCode()) ? 409 : "AUTH".equals(e.getCode()) ? 401 : 422;
            write(resp, st, fail(e.getCode(), e.getMessage()));
        } catch (Throwable t) {
            String user = ctx == null ? null : ctx.user;
            Log.error("api." + action, t.toString());
            AdminSvc.logError(user, "api." + action, t.toString());
            write(resp, 500, fail("ERROR", "The server could not complete the request. Reference logged."));
        }
    }

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        write(resp, 405, fail("METHOD", "Use POST"));
    }
}
