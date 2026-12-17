package com.pmui.util;

/** Business-rule failure that is safe to show to the user. Code is one of VALIDATION, NOTFOUND, CONFLICT, FORBIDDEN, AUTH. */
public class BizException extends RuntimeException {
    private static final long serialVersionUID = 1L;
    private final String code;

    public BizException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String getCode() {
        return code;
    }

    public static BizException invalid(String msg) {
        return new BizException("VALIDATION", msg);
    }

    public static BizException notFound(String what) {
        return new BizException("NOTFOUND", what + " not found");
    }

    public static BizException conflict(String msg) {
        return new BizException("CONFLICT", msg);
    }

    public static BizException forbidden(String msg) {
        return new BizException("FORBIDDEN", msg);
    }
}
