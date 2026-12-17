package com.pmui.sec;

import com.pmui.util.BizException;
import java.util.Set;

/** Authenticated caller resolved from the session token on every request. */
public final class Ctx {
    public final String token;
    public final long userId;
    public final String user;
    public final String role;
    public final Set<String> perms;

    public Ctx(String token, long userId, String user, String role, Set<String> perms) {
        this.token = token;
        this.userId = userId;
        this.user = user;
        this.role = role;
        this.perms = perms;
    }

    public boolean has(String perm) {
        return perms.contains(perm);
    }

    public void require(String perm) {
        if (!perms.contains(perm)) {
            throw BizException.forbidden("Your role (" + role + ") lacks permission " + perm);
        }
    }

    /** Test/job helper: caller with an explicit permission set. */
    public static Ctx system(String name, Set<String> perms) {
        return new Ctx("-", 0L, name, "SYSTEM", perms);
    }
}
