/* app.js - login, role-based menu, session handling, status bar. */
var App = {
    clock: null, poller: null,

    /** Menu definition: [label, permission, opener]. A top menu is shown only if at least one item is permitted. */
    menus: function() {
        var W = Workspace;
        return [
            ['Policy', [
                ['Customer Search', 'CUST_READ', function() { W.open('custsearch', 'Customer Search', Screens.customerSearch); }],
                ['New Customer...', 'CUST_WRITE', function() { Screens.newCustomer(); }],
                ['Policy Search', 'POL_READ', function() { W.open('polsearch', 'Policy Search', Screens.policySearch); }],
                ['New Quote', 'POL_QUOTE', function() { Screens.newQuote(); }]
            ]],
            ['Claims', [
                ['Claim Search', 'CLAIM_READ', function() { W.open('claimsearch', 'Claim Search', Screens.claimSearch); }],
                ['New FNOL...', 'CLAIM_WRITE', function() { Screens.fnolLookup(); }],
                ['Payment Approvals', 'CLAIM_READ', function() { W.open('payq', 'Payment Approvals', Screens.paymentQueue); }]
            ]],
            ['Underwriting', [
                ['Referral Queue', 'UW_READ', function() { W.open('refq', 'Referral Queue', Screens.referralQueue); }],
                ['Rate Tables', 'UW_READ', function() { W.open('rates', 'Rate Tables', Screens.rateTables); }],
                ['Moratoria', 'UW_READ', function() { W.open('mor', 'Moratoria', Screens.moratoria); }],
                ['Reinsurance', 'UW_READ', function() { W.open('reins', 'Reinsurance', Screens.reinsurance); }]
            ]],
            ['Billing', [
                ['Billing Inquiry', 'BILL_READ', function() { W.open('billing', 'Billing Inquiry', Screens.billing); }],
                ['Refund Processing', 'BILL_READ', function() { W.open('refunds', 'Refunds', Screens.refundQueue); }],
                ['Commission Statement', 'BILL_READ', function() { W.open('comm', 'Commissions', Screens.commissions); }]
            ]],
            ['Work', [
                ['My Tasks', 'TASK_READ', function() { W.open('tasks', 'My Tasks', Screens.taskQueue); }],
                ['Diary Manager', 'TASK_READ', function() { W.open('diary', 'Diary', Screens.diaryManager); }],
                ['Notifications', 'READ_ANY', function() { W.open('notif', 'Notifications', Screens.notifications); }],
                ['Reports', 'REPORT_RUN', function() { W.open('reports', 'Reports', Screens.reports); }]
            ]],
            ['Admin', [
                ['Batch Job Monitor', 'JOB_READ', function() { W.open('jobs', 'Batch Jobs', Screens.jobs); }],
                ['Audit Viewer', 'AUDIT_READ', function() { W.open('audit', 'Audit', Screens.audit); }],
                ['Error Log', 'AUDIT_READ', function() { W.open('errors', 'Error Log', Screens.errors); }],
                ['User Management', 'ADMIN', function() { W.open('users', 'Users', Screens.users); }],
                ['Role Permissions', 'ADMIN', function() { W.open('perms', 'Role Permissions', Screens.rolePerms); }],
                ['System Configuration', 'ADMIN', function() { W.open('config', 'Configuration', Screens.config); }],
                ['Lookup Maintenance', 'ADMIN', function() { W.open('lookups', 'Lookups', Screens.lookups); }],
                ['Letter Templates', 'DOC_ADMIN', function() { W.open('tmpl', 'Templates', Screens.templates); }],
                ['System Information', 'ADMIN', function() { W.open('system', 'System', Screens.system); }]
            ]]
        ];
    },

    start: function() {
        $('login-view').show();
        $('login-user').focus();
        $('login-form').observe('submit', function(ev) { ev.stop(); App.login(); });
        $('logout-link').observe('click', function(ev) { ev.stop(); App.logout(); });
        $('pwd-link').observe('click', function(ev) { ev.stop(); App.changePassword(); });
        $('notif-link').observe('click', function(ev) { ev.stop(); Workspace.open('notif', 'Notifications', Screens.notifications); });
        document.observe('click', function(ev) { if (!ev.element().up('#menubar')) { $$('#menubar > li.open').invoke('removeClassName', 'open'); } });
        document.observe('keydown', function(ev) { if (ev.keyCode === Event.KEY_ESC) { if (Modal.current) { Modal.close(); } $$('#menubar > li.open').invoke('removeClassName', 'open'); } });
    },

    login: function() {
        var m = $('login-msg'); m.hide();
        Api.call('auth.login', { username: $F('login-user'), password: $F('login-pass') }, function(d) {
            $('login-pass').value = '';
            Session.save(d);
            App.enter(d.mustChange === true);
        }, { button: 'login-btn', onError: function(e) { m.update(UI.esc(e.message)).show(); } });
    },

    enter: function(mustChange) {
        $('login-view').hide(); $('app-view').show();
        $('st-user').update('User: ' + UI.esc(Session.user)); $('st-role').update('Role: ' + UI.esc(Session.role));
        App.buildMenu();
        Workspace.open('dash', 'Dashboard', Screens.dashboard);
        App.tick(); App.clock = window.setInterval(App.tick, 30000);
        App.poller = new PeriodicalExecuter(function() { Api.call('notify.list', {}, function(d) { App.setUnread(d.unread); }, { silent: true, onError: function() { } }); }, 60);
        if (mustChange) { UI.toast('You must change your temporary password', 'error'); App.changePassword(); }
    },

    buildMenu: function() {
        var bar = $('menubar'); bar.update('');
        App.menus().each(function(top) {
            var items = top[1].select(function(i) { return Session.has(i[1]); });
            if (!items.length) { return; }
            var li = new Element('li').update(UI.esc(top[0]));
            var ul = new Element('ul');
            items.each(function(i) {
                var it = new Element('li').update(UI.esc(i[0]));
                it.observe('click', function(ev) { ev.stop(); li.removeClassName('open'); i[2](); });
                ul.insert(it);
            });
            li.insert(ul);
            li.observe('click', function() { var was = li.hasClassName('open'); $$('#menubar > li.open').invoke('removeClassName', 'open'); if (!was) { li.addClassName('open'); } });
            bar.insert(li);
        });
    },

    tick: function() { var d = new Date(); $('st-time').update(Fmt.today(0) + ' ' + (d.getHours() < 10 ? '0' : '') + d.getHours() + ':' + (d.getMinutes() < 10 ? '0' : '') + d.getMinutes()); },

    setUnread: function(n) { var b = $('notif-count'); b.update(n); b.className = 'badge' + (n > 0 ? '' : ' zero'); },

    reset: function() {
        if (App.clock) { window.clearInterval(App.clock); App.clock = null; }
        if (App.poller) { App.poller.stop(); App.poller = null; }
        Modal.close(); Workspace.closeAll(); Session.clear();
        $('menubar').update(''); $('app-view').hide(); $('login-view').show();
        $('login-user').focus();
    },

    logout: function() { Api.call('auth.logout', {}, function() { App.reset(); }, { onError: function() { App.reset(); } }); },

    sessionExpired: function() {
        App.reset();
        $('login-msg').update('Your session expired. Please sign in again.').show();
    },

    changePassword: function() {
        Modal.form('Change password', '<div class="row"><label>Current password</label><input type="password" name="oldPassword" class="w-m" autocomplete="off" /></div><div class="row"><label>New password</label><input type="password" name="newPassword" class="w-m" autocomplete="off" /></div>' +
            '<p class="small">At least 8 characters with a letter and a digit.</p>', 'Change', 'auth.password', function() { UI.toast('Password changed'); });
    }
};
