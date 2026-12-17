/* core.js - session, AJAX transport, formatting. Uses Prototype 1.7.1 Ajax.Request, Hash, Object extensions. */
var Session = {
    token: null, user: null, role: null, fullName: null, perms: [],
    has: function(p) { return this.perms.indexOf(p) >= 0; },
    save: function(d) {
        this.token = d.token; this.user = d.username; this.role = d.role; this.fullName = d.fullName; this.perms = d.perms;
    },
    clear: function() { this.token = null; this.user = null; this.role = null; this.perms = []; }
};

var Fmt = {
    money: function(v) {
        if (v === null || v === undefined || v === '') { return ''; }
        var n = parseFloat(v);
        if (isNaN(n)) { return String(v).escapeHTML(); }
        var neg = n < 0; n = Math.abs(n);
        var s = n.toFixed(2).replace(/(\d)(?=(\d{3})+\.)/g, '$1,');
        return (neg ? '-' : '') + '$' + s;
    },
    plain: function(v) { return (v === null || v === undefined) ? '' : String(v).escapeHTML(); },
    tag: function(v) { return v ? '<span class="tag ' + String(v).escapeHTML() + '">' + String(v).escapeHTML() + '</span>' : ''; },
    date: function(v) { return v ? String(v).substring(0, 10) : ''; },
    ts: function(v) { return v ? String(v).substring(0, 16) : ''; },
    bool: function(v) { return v === true ? 'Yes' : (v === false ? 'No' : ''); },
    today: function(offsetDays) {
        var d = new Date(); d.setDate(d.getDate() + (offsetDays || 0));
        return d.getFullYear() + '-' + (d.getMonth() < 9 ? '0' : '') + (d.getMonth() + 1) + '-' + (d.getDate() < 10 ? '0' : '') + d.getDate();
    }
};

var Api = {
    pending: 0,
    /**
     * call(action, params, onSuccess, options)
     * options.onError(err) overrides default error display; options.button is disabled while the request runs
     * (duplicate-submission prevention); options.silent suppresses the busy indicator.
     */
    call: function(action, params, onSuccess, options) {
        options = options || {};
        var btn = options.button ? $(options.button) : null;
        if (btn) {
            if (btn.disabled) { return; }
            btn.disabled = true;
        }
        if (!options.silent) { Api.busy(+1); }
        new Ajax.Request('api/' + action, {
            method: 'post',
            parameters: params || {},
            requestHeaders: Session.token ? { 'X-Session': Session.token } : {},
            onSuccess: function(t) {
                var r = t.responseJSON;
                if (!r) { r = { ok: false, code: 'ERROR', message: 'Unreadable server response' }; }
                Api.setConn(true);
                if (r.ok) { if (onSuccess) { onSuccess(r.data); } }
                else { Api.fail(r, options); }
            },
            onFailure: function(t) {
                var r = t.responseJSON;
                if (r && r.message) {
                    Api.setConn(true);
                    if (r.code === 'SESSION') { App.sessionExpired(); return; }
                    Api.fail(r, options);
                } else {
                    Api.setConn(false);
                    Api.fail({ code: 'NETWORK', message: 'Cannot reach the server. Check that it is running and try again.' }, options);
                }
            },
            onException: function(req, e) {
                Api.setConn(false);
                Api.fail({ code: 'NETWORK', message: 'The request could not be completed: ' + (e && e.message ? e.message : e) }, options);
            },
            onComplete: function() {
                if (!options.silent) { Api.busy(-1); }
                if (btn) { btn.disabled = false; }
            }
        });
    },
    fail: function(err, options) {
        if (options && options.onError) { options.onError(err); return; }
        UI.toast(err.message, 'error');
    },
    busy: function(d) {
        Api.pending += d;
        var el = $('st-busy');
        if (el) { el.style.display = Api.pending > 0 ? '' : 'none'; }
    },
    setConn: function(ok) {
        var el = $('st-conn');
        if (!el) { return; }
        el.update(ok ? 'Connected' : 'Server unavailable');
        el.className = ok ? 'ok' : 'bad';
    },
    /** Navigates the browser to a download URL (token in query because a browser navigation cannot send headers). */
    downloadUrl: function(path, params) {
        var q = $H(params || {}); q.set('t', Session.token);
        return 'download/' + path + '?' + q.toQueryString();
    }
};
