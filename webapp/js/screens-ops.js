/* screens-ops.js - dashboard, reports, jobs, administration, audit, templates, system info. */
Screens.dashboard = function(panel) {
    panel.update('<h2>Welcome, ' + UI.esc(Session.fullName) + '</h2><div class="small">Role ' + UI.esc(Session.role) + '</div><div class="cards"></div><h3>Quick actions</h3><div class="quick"></div>');
    Api.call('dashboard', {}, function(d) {
        var cards = [['Open claims', d.openClaims, '', function() { Workspace.open('claimsearch', 'Claim Search', Screens.claimSearch); }], ['Active policies', d.activePolicies, 'green', function() { Workspace.open('polsearch', 'Policy Search', Screens.policySearch); }],
            ['My tasks', d.myTasks, 'orange', function() { Workspace.open('tasks', 'My Tasks', Screens.taskQueue); }], ['Overdue tasks', d.overdueTasks, 'red', function() { Workspace.open('tasks', 'My Tasks', Screens.taskQueue); }],
            ['Pending referrals', d.pendingReferrals, 'orange', function() { Workspace.open('refq', 'Referral Queue', Screens.referralQueue); }], ['Overdue invoices', d.overdueInvoices, 'red', function() { Workspace.open('billing', 'Billing', Screens.billing); }],
            ['SIU flagged claims', d.flaggedClaims, 'red', function() { Workspace.open('claimsearch', 'Claim Search', Screens.claimSearch); }], ['Unread notifications', d.unreadNotifications, '', function() { Workspace.open('notif', 'Notifications', Screens.notifications); }]];
        var c = panel.down('.cards'); c.update('');
        cards.each(function(x) {
            var el = new Element('div', { 'class': 'card ' + x[2] }).update('<div class="small">' + x[0] + '</div><div class="v">' + x[1] + '</div>');
            el.observe('click', x[3]); c.insert(el);
        });
        App.setUnread(d.unreadNotifications);
    });
    var q = panel.down('.quick');
    [['New Quote', function() { Screens.newQuote(); }, 'POL_QUOTE'], ['New FNOL', function() { Screens.fnolLookup(); }, 'CLAIM_WRITE'], ['Customer Search', function() { Workspace.open('custsearch', 'Customer Search', Screens.customerSearch); }, 'CUST_READ'],
        ['Claim Search', function() { Workspace.open('claimsearch', 'Claim Search', Screens.claimSearch); }, 'CLAIM_READ'], ['My Tasks', function() { Workspace.open('tasks', 'My Tasks', Screens.taskQueue); }, 'TASK_READ'], ['Reports', function() { Workspace.open('reports', 'Reports', Screens.reports); }, 'REPORT_RUN']].each(function(a) {
        if (!Session.has(a[2])) { return; }
        var b = new Element('button', { 'class': 'btn', type: 'button' }).update(a[0]); b.observe('click', a[1]); q.insert(b);
    });
};

Screens.reports = function(panel) {
    var defs = [['POLICY_PRODUCTION', 'Policy production'], ['CLAIMS_LOSS_RUN', 'Claims loss run'], ['CLAIMS_AGING', 'Open claims aging'], ['BILLING_AGING', 'Past-due invoices'], ['COMMISSIONS', 'Commissions by agent'], ['OPERATIONS', 'Batch job summary']];
    panel.update('<h2>Reports</h2><fieldset><legend>Parameters</legend><div class="row"><label>Report</label><select class="rp">' + UI.options(defs.map(function(d) { return { v: d[0], l: d[1] }; }), 'v', 'l') + '</select></div>' +
        '<div class="row"><label>From / To</label><input type="text" class="fr w-s" placeholder="yyyy-mm-dd" /> <input type="text" class="to w-s" placeholder="yyyy-mm-dd" /> <label style="width:auto;margin-left:12px">Status</label> <input type="text" class="stt w-s" /></div>' +
        '<div class="row"><button class="btn primary run">Run</button><button class="btn csv">Export CSV</button><button class="btn" onclick="window.print()">Print</button></div></fieldset><div class="msg error er" style="display:none"></div><div class="meta small"></div><div class="res"></div>');
    var params = function() { return { report: panel.down('.rp').value, from: panel.down('.fr').value, to: panel.down('.to').value, status: panel.down('.stt').value }; };
    panel.down('.run').observe('click', function(ev) {
        panel.down('.er').hide();
        Api.call('report.run', params(), function(d) {
            panel.down('.meta').update('Generated ' + UI.esc(d.generated) + ' by ' + UI.esc(d.generatedBy) + ' - ' + d.count + ' row(s)');
            if (!d.rows.length) { panel.down('.res').update('<div class="empty">No rows match the selected filters.</div>'); return; }
            var keys = Object.keys(d.rows[0]);
            var cols = keys.map(function(k) {
                var money = /premium|amount|reserve|paid|fee|commission|total/i.test(k) && !/policies|runs|items/.test(k);
                return money ? Cols.money(k, k.replace(/_/g, ' ')) : { key: k, title: k.replace(/_/g, ' ') };
            });
            new Grid(panel.down('.res'), cols).render(d.rows);
        }, { button: ev.element(), onError: function(e) { panel.down('.er').update(UI.esc(e.message)).show(); } });
    });
    panel.down('.csv').observe('click', function() { window.location.href = Api.downloadUrl('report.csv', params()); });
};

Screens.jobs = function(panel) {
    panel.update('<h2>Batch Job Monitor</h2><div class="toolbar"><button class="btn rl">Refresh</button></div><div class="jg"></div><h3>Run history</h3><div class="hg"></div>');
    var canRun = Session.has('JOB_RUN');
    var jg = new Grid(panel.down('.jg'), [Cols.text('code', 'Job'), Cols.text('description', 'What it does'), Cols.text('schedule', 'Schedule'),
        { key: 'last', title: 'Last run', fmt: function(v) { return v ? Fmt.tag(v.status) + ' ' + Fmt.ts(v.started) + ' (' + UI.esc(v.processed) + ')' : '<span class="small">never</span>'; } },
        { key: 'code', title: '', fmt: function(v) { return canRun ? '<button class="btn small run" data-j="' + v + '">Run now</button>' : ''; } }],
        { afterRender: function(c) { c.select('.run').each(function(b) { b.observe('click', function() { Api.call('job.run', { job: b.readAttribute('data-j') }, function(r) { UI.toast(r.job + ': ' + r.message); load(); }, { button: b }); }); }); } });
    var hg = new Grid(panel.down('.hg'), [{ key: 'run_id', title: '#', cls: 'num' }, Cols.text('job_code', 'Job'), Cols.tag('status', 'Status'), Cols.ts('started', 'Started'), Cols.ts('finished', 'Finished'), { key: 'processed', title: 'Items', cls: 'num' }, Cols.text('message', 'Message'), Cols.text('run_by', 'By')], { empty: 'No runs yet.' });
    var load = function() { Api.call('job.list', {}, function(d) { jg.render(d.jobs); hg.render(d.runs); }); };
    panel.down('.rl').observe('click', load); load();
};

Screens.users = function(panel) {
    panel.update('<h2>User Management</h2><div class="toolbar"><button class="btn nw">New user...</button></div><div class="res"></div>');
    var roles = [];
    var grid = new Grid(panel.down('.res'), [Cols.text('username', 'User'), Cols.text('full_name', 'Name'), Cols.text('role_code', 'Role'), Cols.tag('status', 'Status'), { key: 'failed_logins', title: 'Failed', cls: 'num' }, Cols.ts('last_login', 'Last login'), { key: 'must_change', title: 'Must change pwd', fmt: Fmt.bool },
        { key: 'user_id', title: '', fmt: function(v, r) { return '<button class="btn small ed" data-i="' + v + '">Edit</button><button class="btn small rs" data-i="' + v + '">Reset password</button>'; } }],
        { afterRender: function(c, rows) {
            c.select('.ed').each(function(b) { b.observe('click', function() {
                var u = rows.find(function(x) { return String(x.user_id) === b.readAttribute('data-i'); });
                Modal.form('Edit ' + u.username, '<div class="row"><label>Full name</label><input type="text" name="fullName" class="w-l" value="' + UI.esc(u.full_name) + '" /></div><div class="row"><label>Role</label><select name="role">' + UI.options(roles, 'role_code', 'role_code').replace('value="' + u.role_code + '"', 'value="' + u.role_code + '" selected="selected"') + '</select></div>' +
                    '<div class="row"><label>Status</label><select name="status"><option>ACTIVE</option><option>DISABLED</option><option>LOCKED</option></select></div>', 'Save', 'admin.user.update', function() { UI.toast('User updated'); load(); }, { id: u.user_id });
                $('modal-form').down('[name=status]').value = u.status; }); });
            c.select('.rs').each(function(b) { b.observe('click', function() { Modal.form('Reset password', '<div class="row"><label>Temporary password</label><input type="password" name="tempPassword" class="w-m" autocomplete="off" /></div><p class="small">8+ characters with a letter and a digit. The user must change it at next sign-in; open sessions are closed.</p>', 'Reset', 'admin.user.reset', function() { UI.toast('Password reset'); load(); }, { id: b.readAttribute('data-i') }); }); }); } });
    var load = function() { Api.call('admin.users', {}, function(rows) { grid.render(rows); }); };
    Api.call('admin.roles', {}, function(r) { roles = r; });
    panel.down('.nw').observe('click', function() { Modal.form('New user', '<div class="row"><label>Username</label><input type="text" name="username" class="w-m" /></div><div class="row"><label>Full name</label><input type="text" name="fullName" class="w-l" /></div><div class="row"><label>Email</label><input type="text" name="email" class="w-l" /></div><div class="row"><label>Role</label><select name="role">' + UI.options(roles, 'role_code', 'role_code') + '</select></div><div class="row"><label>Temporary password</label><input type="password" name="tempPassword" class="w-m" autocomplete="off" /></div>', 'Create', 'admin.user.create', function() { UI.toast('User created'); load(); }); });
    load();
};

Screens.rolePerms = function(panel) {
    panel.update('<h2>Role Permissions</h2><div class="toolbar"><select class="rl"></select> <button class="btn primary sv">Save permissions</button></div><div class="msg error er" style="display:none"></div><div class="pl"></div>');
    var load = function() {
        Api.call('admin.perms', { role: panel.down('.rl').value }, function(d) {
            var h = '<table class="grid"><thead><tr><th>Granted</th><th>Permission</th><th>Description</th></tr></thead><tbody>';
            d.all.each(function(p) { h += '<tr><td><input type="checkbox" value="' + UI.esc(p.perm_code) + '" ' + (d.granted.indexOf(p.perm_code) >= 0 ? 'checked="checked"' : '') + ' /></td><td>' + UI.esc(p.perm_code) + '</td><td>' + UI.esc(p.description) + '</td></tr>'; });
            panel.down('.pl').update(h + '</tbody></table>');
        });
    };
    Api.call('admin.roles', {}, function(rs) { panel.down('.rl').update(UI.options(rs, 'role_code', function(r) { return r.role_code + ' - ' + r.description; })); load(); });
    panel.down('.rl').observe('change', load);
    panel.down('.sv').observe('click', function(ev) {
        var perms = panel.select('.pl input:checked').map(function(i) { return i.value; }).join(',');
        panel.down('.er').hide();
        Api.call('admin.perms.save', { role: panel.down('.rl').value, perms: perms }, function(d) { UI.toast(d.count + ' permission(s) saved'); }, { button: ev.element(), onError: function(e) { panel.down('.er').update(UI.esc(e.message)).show(); } });
    });
};

Screens.config = function(panel) {
    panel.update('<h2>System Configuration</h2><div class="res"></div>');
    var grid = new Grid(panel.down('.res'), [Cols.text('cfg_key', 'Key'), Cols.text('cfg_value', 'Value'), Cols.text('description', 'Description'), { key: 'cfg_key', title: '', fmt: function(v, r) { return '<button class="btn small ed" data-k="' + UI.esc(v) + '" data-v="' + UI.esc(r.cfg_value) + '">Edit</button>'; } }],
        { afterRender: function(c) { c.select('.ed').each(function(b) { b.observe('click', function() { Modal.form('Edit ' + b.readAttribute('data-k'), '<div class="row"><label>Value</label><input type="text" name="value" class="w-l" value="' + UI.esc(b.readAttribute('data-v')) + '" /></div>', 'Save', 'admin.config.save', function() { UI.toast('Saved'); load(); }, { key: b.readAttribute('data-k') }); }); }); } });
    var load = function() { Api.call('admin.config', {}, function(rows) { grid.render(rows); }); };
    load();
};

Screens.lookups = function(panel) {
    panel.update('<h2>Lookup Maintenance</h2><div class="toolbar"><button class="btn nw">Add / update value...</button></div><div class="res"></div>');
    var grid = new Grid(panel.down('.res'), [Cols.text('lookup_type', 'Type'), Cols.text('code', 'Code'), Cols.text('label', 'Label'), { key: 'sort_order', title: 'Sort', cls: 'num' }, { key: 'active', title: 'Active', fmt: Fmt.bool }]);
    var load = function() { LOOKUPS.cache = {}; Api.call('lookup.list', {}, function(rows) { grid.render(rows); }); };
    panel.down('.nw').observe('click', function() { Modal.form('Lookup value', '<div class="row"><label>Type</label><input type="text" name="type" class="w-m" /></div><div class="row"><label>Code</label><input type="text" name="code" class="w-m" /></div><div class="row"><label>Label</label><input type="text" name="label" class="w-l" /></div><div class="row"><label>Active</label><select name="active"><option>true</option><option>false</option></select></div>', 'Save', 'lookup.save', function() { UI.toast('Saved'); load(); }); });
    load();
};

Screens.templates = function(panel) {
    panel.update('<h2>Correspondence Templates</h2><p class="small">Tokens: {{name}} {{policyNo}} {{effDate}} {{expDate}} {{premium}} {{today}} {{cancelDate}}. Unknown tokens are rejected on save.</p><div class="toolbar"><button class="btn nw">New / replace template...</button></div><div class="res"></div>');
    var grid = new Grid(panel.down('.res'), [Cols.text('tmpl_code', 'Code'), Cols.text('name', 'Name'), Cols.text('subject', 'Subject'), { key: 'body', title: 'Body', fmt: function(v) { return '<span class="small">' + UI.esc(String(v).substring(0, 90)) + '...</span>'; } }],
        { onRow: function(r) { Modal.open(r.name, '<pre class="letter">' + UI.esc(r.subject + '\n\n' + r.body) + '</pre>', [{ label: 'Close', handler: Modal.close }]); } });
    var load = function() { Api.call('letter.templates', {}, function(rows) { grid.render(rows); }); };
    panel.down('.nw').observe('click', function() { Modal.form('Template', '<div class="row"><label>Code</label><input type="text" name="code" class="w-m" /></div><div class="row"><label>Name</label><input type="text" name="name" class="w-l" /></div><div class="row"><label>Subject</label><input type="text" name="subject" class="w-l" /></div><div class="row"><label>Body</label><textarea name="body" style="height:120px"></textarea></div>', 'Save', 'letter.template.save', function() { UI.toast('Template saved'); load(); }); });
    load();
};

Screens.audit = function(panel) {
    SearchScreen.build(panel, { title: 'Audit Viewer', action: 'admin.audit', autoRun: true,
        form: '<div class="row"><label>User</label><input type="text" name="user" class="w-m" /> <label style="width:auto;margin-left:12px">Action prefix</label> <input type="text" name="action" class="w-m" /> <label style="width:auto;margin-left:12px">Entity</label> <input type="text" name="entity" class="w-m" /> <label style="width:auto;margin-left:12px">Outcome</label> <select name="outcome"><option value=""></option><option>OK</option><option>FAIL</option></select> <label style="width:auto;margin-left:12px">From</label> <input type="text" name="from" class="w-s" placeholder="yyyy-mm-dd" /></div>',
        columns: [Cols.ts('ts', 'When'), Cols.text('username', 'User'), Cols.text('action', 'Action'), Cols.text('entity', 'Entity'), Cols.text('entity_id', 'Id'), Cols.tag('outcome', 'Outcome'), Cols.text('detail', 'Detail')] });
};

Screens.errors = function(panel) {
    panel.update('<h2>Error Log</h2><div class="toolbar"><button class="btn rl">Refresh</button></div><div class="res"></div>');
    var grid = new Grid(panel.down('.res'), [Cols.ts('ts', 'When'), Cols.text('username', 'User'), Cols.text('source', 'Source'), Cols.text('message', 'Message')], { empty: 'No errors logged.' });
    var load = function() { Api.call('admin.errors', {}, function(rows) { grid.render(rows); }); };
    panel.down('.rl').observe('click', load); load();
};

Screens.system = function(panel) {
    panel.update('<h2>System Information</h2><div class="res"></div>');
    Api.call('admin.system', {}, function(d) {
        var h = '<table class="kv">';
        $H(d).each(function(p) { h += '<tr><td class="k">' + UI.esc(p.key) + '</td><td>' + UI.esc(p.value) + '</td></tr>'; });
        panel.down('.res').update(h + '</table><p class="small">Prototype ' + Prototype.Version + ' - browser: ' + UI.esc(navigator.userAgent) + '</p>');
    });
};
