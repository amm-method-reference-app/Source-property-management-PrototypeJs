package com.pmui.web;

import com.pmui.sec.Ctx;
import com.pmui.util.Params;

/** One API action. 'auth' false means callable without a session (login only). */
public interface Handler {
    Object handle(Ctx c, Params p) throws Exception;
}
