/* widgets.js - tabbed workspace, modal dialogs, result grids, form helpers (Prototype Class.create style). */
var UI = {
    toastTimer: null,
    toast: function(msg, kind) {
        var t = $('toast');
        t.update(String(msg).escapeHTML());
        t.className = kind === 'error' ? 'error' : '';
        t.show();
        if (UI.toastTimer) { window.clearTimeout(UI.toastTimer); }
        UI.toastTimer = window.setTimeout(function() { t.hide(); }, kind === 'error' ? 7000 : 3500);
    },
    esc: function(s) { return String(s === null || s === undefined ? '' : s).escapeHTML(); },
    /** Reads all named fields of a container into a plain hash; checkboxes become 'true'/'false'. */
    read: function(root) {
        var out = {};
        $(root).select('input, select, textarea').each(function(el) {
            if (!el.name) { return; }
            if (el.type === 'checkbox') { out[el.name] = el.checked ? 'true' : 'false'; }
            else if (el.type !== 'button' && el.type !== 'submit') { out[el.name] = el.value; }
        });
        return out;
    },
    clearErrors: function(root) { $(root).select('.field-error').invoke('removeClassName', 'field-error'); },
    option: function(value, label, selected) {
        return '<option value="' + UI.esc(value) + '"' + (selected ? ' selected="selected"' : '') + '>' + UI.esc(label) + '</option>';
    },
    options: function(rows, valueKey, labelKey, blank) {
        var h = blank !== undefined ? UI.option('', blank) : '';
        rows.each(function(r) { h += UI.option(r[valueKey], typeof labelKey === 'function' ? labelKey(r) : r[labelKey]); });
        return h;
    },
    msg: function(kind, text) { return '<div class="msg ' + kind + '">' + UI.esc(text) + '</div>'; }
};

/** Modal dialog with a single form body. */
var Modal = {
    current: null,
    open: function(title, bodyHtml, buttons) {
        var m = $('modal');
        var h = '<div class="m-title">' + UI.esc(title) + '</div><div class="m-body">' + bodyHtml + '<div class="msg error" id="modal-err" style="display:none"></div></div><div class="m-btns">';
        buttons.each(function(b, i) { h += '<button type="button" class="btn ' + (b.cls || '') + '" id="modal-btn-' + i + '">' + UI.esc(b.label) + '</button>'; });
        h += '</div>';
        m.update(h);
        $('modal-mask').show(); m.show();
        buttons.each(function(b, i) {
            $('modal-btn-' + i).observe('click', function() { b.handler($('modal-btn-' + i)); });
        });
        var first = m.down('input[type=text], select, textarea');
        if (first) { first.focus(); }
        Modal.current = m;
    },
    error: function(text) { var e = $('modal-err'); if (e) { e.update(UI.esc(text)).show(); } },
    close: function() { $('modal').hide().update(''); $('modal-mask').hide(); Modal.current = null; },
    /** form(title, fieldsHtml, okLabel, action, paramsFn, onDone): standard submit-and-close dialog. */
    form: function(title, fieldsHtml, okLabel, action, onDone, extra) {
        Modal.open(title, '<div id="modal-form">' + fieldsHtml + '</div>', [
            { label: okLabel, cls: 'primary', handler: function(btn) {
                var p = UI.read('modal-form');
                if (extra) { Object.extend(p, typeof extra === 'function' ? extra() : extra); }
                Api.call(action, p, function(d) { Modal.close(); if (onDone) { onDone(d); } }, { button: btn, onError: function(e) { Modal.error(e.message); } });
            } },
            { label: 'Cancel', handler: function() { Modal.close(); } }
        ]);
    },
    confirm: function(title, text, okLabel, action, params, onDone) {
        Modal.open(title, '<p>' + UI.esc(text) + '</p>', [
            { label: okLabel, cls: 'danger', handler: function(btn) {
                Api.call(action, params, function(d) { Modal.close(); if (onDone) { onDone(d); } }, { button: btn, onError: function(e) { Modal.error(e.message); } });
            } },
            { label: 'Cancel', handler: function() { Modal.close(); } }
        ]);
    }
};

/**
 * Grid: renders rows into a table. columns: [{key, title, cls, fmt}], options: {onRow(row), empty, rowId}.
 * Result tables never exceed the server-side row cap; the footer states the row count.
 */
var Grid = Class.create({
    initialize: function(container, columns, options) {
        this.container = $(container);
        this.columns = columns;
        this.options = options || {};
        this.rows = [];
    },
    render: function(rows) {
        this.rows = rows || [];
        if (this.rows.length === 0) {
            this.container.update('<div class="empty">' + UI.esc(this.options.empty || 'No records found.') + '</div>');
            return;
        }
        var self = this;
        var tpl = new Template('<th class="#{cls}">#{title}</th>');
        var h = '<table class="grid"><thead><tr>';
        this.columns.each(function(c) { h += tpl.evaluate({ cls: c.cls || '', title: UI.esc(c.title) }); });
        h += '</tr></thead><tbody>';
        this.rows.each(function(r, i) {
            h += '<tr class="' + (i % 2 ? 'odd' : '') + (self.options.onRow ? ' clickable' : '') + '" data-i="' + i + '">';
            self.columns.each(function(c) {
                var raw = c.fmt ? c.fmt(r[c.key], r) : UI.esc(r[c.key]);
                h += '<td class="' + (c.cls || '') + '">' + raw + '</td>';
            });
            h += '</tr>';
        });
        h += '</tbody></table><div class="small">' + this.rows.length + ' row(s)</div>';
        this.container.update(h);
        if (this.options.onRow) {
            this.container.select('tbody tr').each(function(tr) {
                tr.observe('click', function(ev) {
                    if (ev.element().match('button, a, input')) { return; }
                    self.options.onRow(self.rows[parseInt(tr.readAttribute('data-i'), 10)]);
                });
            });
        }
        if (this.options.afterRender) { this.options.afterRender(this.container, this.rows); }
    }
});

var Cols = {
    money: function(key, title) { return { key: key, title: title, cls: 'num', fmt: function(v) { return Fmt.money(v); } }; },
    date: function(key, title) { return { key: key, title: title, fmt: function(v) { return Fmt.date(v); } }; },
    ts: function(key, title) { return { key: key, title: title, fmt: function(v) { return Fmt.ts(v); } }; },
    tag: function(key, title) { return { key: key, title: title, fmt: function(v) { return Fmt.tag(v); } }; },
    text: function(key, title) { return { key: key, title: title }; }
};

/** Tabbed workspace: one panel per screen key; opening an open screen just activates it. */
var Workspace = {
    screens: {},
    order: [],
    active: null,
    open: function(key, title, builder, arg) {
        var id = key + (arg !== undefined ? ':' + arg : '');
        if (this.screens[id]) { this.activate(id); return this.screens[id]; }
        var panel = new Element('div', { 'class': 'panel', id: 'panel-' + id.replace(/[^A-Za-z0-9_-]/g, '_') });
        $('panels').insert(panel);
        var tab = new Element('div', { 'class': 'tab' }).update(UI.esc(title) + '<span class="x" title="Close">&times;</span>');
        $('tabs').insert(tab);
        var scr = { id: id, panel: panel, tab: tab, title: title };
        this.screens[id] = scr;
        this.order.push(id);
        tab.observe('click', function(ev) {
            if (ev.element().hasClassName('x')) { Workspace.close(id); } else { Workspace.activate(id); }
        });
        builder(panel, scr);
        this.activate(id);
        return scr;
    },
    activate: function(id) {
        this.order.each(function(k) {
            var s = Workspace.screens[k];
            s.panel.removeClassName('active'); s.tab.removeClassName('active');
        });
        var s = this.screens[id];
        s.panel.addClassName('active'); s.tab.addClassName('active');
        this.active = id;
    },
    close: function(id) {
        var s = this.screens[id];
        if (!s) { return; }
        s.panel.remove(); s.tab.remove();
        delete this.screens[id];
        this.order = this.order.without(id);
        if (this.active === id) { this.active = null; if (this.order.length) { this.activate(this.order[this.order.length - 1]); } }
    },
    closeAll: function() { this.order.clone().each(function(id) { Workspace.close(id); }); }
};

/** Builds a standard search screen: filter form, Search button, result grid. */
var SearchScreen = {
    build: function(panel, cfg) {
        var h = '<h2>' + UI.esc(cfg.title) + '</h2><fieldset><legend>Criteria</legend><form action="#" class="sf">' + cfg.form +
            '<div class="row"><button type="submit" class="btn primary">Search</button><button type="button" class="btn clr">Clear</button>' + (cfg.extraButtons || '') + '</div></form></fieldset>' +
            '<div class="msg error" style="display:none"></div><div class="results"></div>';
        panel.update(h);
        var grid = new Grid(panel.down('.results'), cfg.columns, { onRow: cfg.onRow, empty: cfg.empty, afterRender: cfg.afterRender });
        var form = panel.down('form.sf'), err = panel.down('.msg.error');
        var run = function() {
            err.hide();
            var btn = form.down('button[type=submit]');
            Api.call(cfg.action, Object.extend(UI.read(form), cfg.fixed || {}), function(rows) { grid.render(rows); },
                { button: btn, onError: function(e) { err.update(UI.esc(e.message)).show(); } });
        };
        form.observe('submit', function(ev) { ev.stop(); run(); });
        panel.down('.clr').observe('click', function() { form.reset(); grid.render([]); panel.down('.results').update(''); });
        if (cfg.autoRun) { run(); }
        return { grid: grid, run: run, form: form };
    }
};
