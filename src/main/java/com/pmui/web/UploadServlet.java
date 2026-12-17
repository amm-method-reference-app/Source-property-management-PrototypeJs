package com.pmui.web;

import com.pmui.sec.AuthSvc;
import com.pmui.sec.Ctx;
import com.pmui.svc.WorkflowSvc;
import com.pmui.util.BizException;
import com.pmui.util.Log;
import com.pmui.util.Params;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import org.eclipse.jetty.util.B64Code;

/** POST /upload with form fields entityType, entityId, fileName, mime, description and base64 'data' (read by FileReader in the UI). */
public class UploadServlet extends HttpServlet {
    private static final long serialVersionUID = 1L;

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        req.setCharacterEncoding("UTF-8");
        try {
            Ctx c = AuthSvc.resolve(req.getHeader("X-Session"));
            if (c == null) {
                ApiServlet.write(resp, 401, ApiServlet.fail("SESSION", "Session expired or not signed in"));
                return;
            }
            Params p = ApiServlet.paramsOf(req);
            String b64 = req.getParameter("data");
            if (b64 == null || b64.length() == 0) {
                throw BizException.invalid("No file data received");
            }
            byte[] bytes = B64Code.decode(b64);
            Map<String, Object> r = WorkflowSvc.upload(c, p.req("entityType", "Entity type", 12), p.lng("entityId", "Entity id"),
                    p.str("fileName"), p.str("mime"), bytes, p.opt("description", "Description", 200));
            Map<String, Object> ok = new LinkedHashMap<String, Object>();
            ok.put("ok", Boolean.TRUE);
            ok.put("data", r);
            ApiServlet.write(resp, 200, ok);
        } catch (BizException e) {
            ApiServlet.write(resp, e.getCode().equals("FORBIDDEN") ? 403 : 422, ApiServlet.fail(e.getCode(), e.getMessage()));
        } catch (Throwable t) {
            Log.error("upload", t.toString());
            ApiServlet.write(resp, 500, ApiServlet.fail("ERROR", "Upload failed"));
        }
    }
}
