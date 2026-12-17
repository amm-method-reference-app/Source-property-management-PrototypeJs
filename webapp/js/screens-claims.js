/* screens-claims.js - FNOL, claim search/view, reserves, payments, status, fraud, subrogation, payment approvals. */
Screens.claimSearch = function(panel) {
    SearchScreen.build(panel, {
        title: 'Claim Search', action: 'claim.search',
        form: '<div class="row"><label>Claim #</label><input type="text" name="claimNo" class="w-m" /> <label style="width:auto;margin-left:12px">Policy #</label> <input type="text" name="policyNo" class="w-m" /> <label style="width:auto;margin-left:12px">Insured last name</label> <input type="text" name="lastName" class="w-m" /></div>' +
              '<div class="row"><label>Status</label><select name="status"><option value=""></option><option>OPEN</option><option>INVESTIGATING</option><option>APPROVED</option><option>DENIED</option><option>SETTLED</option><option>CLOSED</option><option>REOPENED</option></select> ' +
              '<label style="width:auto;margin-left:12px">Adjuster</label> <input type="text" name="adjuster" class="w-m" /> <label style="width:auto;margin-left:12px"><input type="checkbox" name="flagged" value="true" /> SIU flagged only</label></div>',
        extraButtons: '<button type="button" class="btn nf">New FNOL...</button><button type="button" class="btn ap">Payment approvals</button>',
        columns: [Cols.text('claim_no', 'Claim #'), Cols.text('policy_no', 'Policy'), Cols.text('insured', 'Insured'), Cols.date('loss_date', 'Loss date'), Cols.text('loss_type', 'Loss'), Cols.tag('status', 'Status'),
            Cols.text('adjuster', 'Adjuster'), Cols.money('total_reserve', 'Reserve'), Cols.money('total_paid', 'Paid'), { key: 'fraud_score', title: 'Fraud', cls: 'num' }, Cols.tag('siu_status', 'SIU')],
        onRow: function(r) { Screens.openClaim(r.claim_id, r.claim_no); }
    });
    panel.down('.nf').observe('click', function() { Screens.fnolLookup(); });
    panel.down('.ap').observe('click', function() { Workspace.open('payq', 'Payment Approvals', Screens.paymentQueue); });
};

Screens.fnolLookup = function() {
    Modal.open('New FNOL - find policy', '<form class="msf" action="#"><input type="text" name="policyNo" class="w-m" placeholder="Policy # (e.g. P500001)" /> <button class="btn primary" type="submit">Find</button></form><div class="mres"></div>', [{ label: 'Close', handler: Modal.close }]);
    var g = new Grid($('modal').down('.mres'), [Cols.text('policy_no', 'Policy'), Cols.text('insured', 'Insured'), Cols.tag('status', 'Status'), Cols.date('eff_date', 'Effective'), Cols.date('exp_date', 'Expires')],
        { onRow: function(r) { Modal.close(); Screens.fnol({ policy_id: r.policy_id, policy_no: r.policy_no }); } });
    $('modal').down('.msf').observe('submit', function(ev) { ev.stop(); Api.call('policy.search', { policyNo: $('modal').down('[name=policyNo]').value, limit: 20 }, function(rows) { g.render(rows); }); });
};

Screens.fnolForCustomer = function(c) {
    if (!c.policies.length) { UI.toast('Customer has no policies', 'error'); return; }
    Screens.fnol({ policy_id: c.policies[0].policy_id, policy_no: c.policies[0].policy_no });
};

Screens.fnol = function(p) {
    LOOKUPS.load('LOSS_TYPE', function(lt) {
        Modal.form('First Notice of Loss - ' + p.policy_no, '<div class="row"><label>Loss date <span class="req">*</span></label><input type="text" name="lossDate" class="w-s" value="' + Fmt.today(-1) + '" /></div>' +
            '<div class="row"><label>Loss type</label><select name="lossType">' + UI.options(lt, 'code', 'code') + '</select> <label style="width:auto;margin-left:10px">CAT code</label> <input type="text" name="catCode" class="w-s" /></div>' +
            '<div class="row"><label>Description <span class="req">*</span></label><textarea name="description"></textarea></div>', 'Submit claim', 'claim.fnol',
            function(d) { UI.toast('Claim ' + d.claim_no + ' opened' + (d.adjuster ? ', assigned to ' + d.adjuster : '') + ', fraud score ' + d.fraud_score); Screens.openClaim(d.claim_id, d.claim_no); }, { policyId: p.policy_id });
    });
};

Screens.openClaim = function(id, no) { Workspace.open('claim', 'Claim ' + no, function(panel) { Screens.renderClaim(panel, id); }, id); };

Screens.renderClaim = function(panel, id) {
    panel.update('<div class="empty">Loading...</div>');
    Api.call('claim.get', { id: id }, function(c) {
        var reload = function() { Screens.renderClaim(panel, id); };
        var remaining = (parseFloat(c.total_reserve) - parseFloat(c.total_paid));
        var h = '<h2>Claim ' + UI.esc(c.claim_no) + ' ' + Fmt.tag(c.status) + ' <span class="small">SIU ' + UI.esc(c.siu_status) + '</span></h2>' +
            '<table class="kv"><tr><td class="k">Policy</td><td><a href="#" class="lp">' + UI.esc(c.policy.policy_no) + '</a> (' + UI.esc(c.policy.insured) + ', ' + UI.esc(c.policy.status) + ')</td><td class="k">Loss</td><td>' + UI.esc(c.loss_type) + ' on ' + Fmt.date(c.loss_date) + ', reported ' + Fmt.date(c.report_date) + '</td></tr>' +
            '<tr><td class="k">Adjuster</td><td>' + UI.esc(c.adjuster) + '</td><td class="k">Financials</td><td>Reserve <b>' + Fmt.money(c.total_reserve) + '</b>, paid <b>' + Fmt.money(c.total_paid) + '</b>, remaining ' + Fmt.money(remaining) + '</td></tr>' +
            '<tr><td class="k">Fraud score</td><td>' + c.fraud_score + '</td><td class="k">Description</td><td>' + UI.esc(c.description) + '</td></tr></table>' +
            '<div class="toolbar"><button class="btn rs">Set reserve...</button><button class="btn pr">Request payment...</button><button class="btn st">Change status...</button><button class="btn as">Assign...</button><button class="btn nt">Add note...</button>' +
            '<button class="btn fr">Fraud / SIU...</button><button class="btn sb">Subrogation...</button><button class="btn dg">Diary...</button><button class="btn dc">Documents</button><button class="btn rf">Refresh</button></div>' +
            '<h3>Payments</h3><div class="pg"></div><h3>Reserve history</h3><div class="rg"></div><h3>Fraud indicators</h3><div class="fg"></div><h3>Subrogation / recovery</h3><div class="sg"></div><h3>Activity</h3><div class="ag"></div>';
        panel.update(h);
        new Grid(panel.down('.pg'), [{ key: 'pay_id', title: '#', cls: 'num' }, Cols.text('payee', 'Payee'), Cols.text('pay_type', 'Type'), Cols.money('amount', 'Amount'), Cols.tag('status', 'Status'), Cols.text('check_no', 'Check'),
            Cols.text('requested_by', 'Requested by'), Cols.text('approved_by', 'Approved by'), { key: 'pay_id', title: '', fmt: function(v, r) {
                var b = '';
                if (r.status === 'PENDING' && Session.has('CLAIM_PAY_APPROVE')) { b += '<button class="btn small pa" data-id="' + v + '" data-d="approve">Approve</button><button class="btn small pa danger" data-id="' + v + '" data-d="reject">Reject</button>'; }
                if (r.status === 'APPROVED' && Session.has('CLAIM_PAY')) { b += '<button class="btn small pi" data-id="' + v + '">Issue</button>'; }
                return b; } }],
            { empty: 'No payments.', afterRender: function(cn) {
                cn.select('.pa').each(function(b) { b.observe('click', function() { Api.call('claim.pay.approve', { payId: b.readAttribute('data-id'), decision: b.readAttribute('data-d') }, function() { UI.toast('Recorded'); reload(); }, { button: b }); }); });
                cn.select('.pi').each(function(b) { b.observe('click', function() { Api.call('claim.pay.issue', { payId: b.readAttribute('data-id') }, function(d) { UI.toast('Issued, check ' + d.check_no); reload(); }, { button: b }); }); }); } }).render(c.payments);
        new Grid(panel.down('.rg'), [Cols.ts('ts', 'When'), Cols.money('prev_amount', 'From'), Cols.money('new_amount', 'To'), Cols.text('reason', 'Reason'), Cols.text('username', 'User')], { empty: 'No reserve changes.' }).render(c.reserves);
        new Grid(panel.down('.fg'), [Cols.text('ind_code', 'Indicator'), Cols.text('description', 'Description'), { key: 'weight', title: 'Weight', cls: 'num' }], { empty: 'No indicators triggered.' }).render(c.fraudHits);
        new Grid(panel.down('.sg'), [Cols.text('target_party', 'Responsible party'), Cols.money('amount_sought', 'Sought'), Cols.money('amount_recovered', 'Recovered'), Cols.tag('status', 'Status'),
            { key: 'sub_id', title: '', fmt: function(v, r) { return r.status === 'OPEN' && Session.has('CLAIM_RECOVERY') ? '<button class="btn small rc" data-id="' + v + '">Record recovery</button>' : ''; } }],
            { empty: 'None.', afterRender: function(cn) { cn.select('.rc').each(function(b) { b.observe('click', function() {
                Modal.form('Record recovery', '<div class="row"><label>Amount</label><input type="text" name="amount" class="w-m" /></div>', 'Record', 'claim.subro.recover', function() { UI.toast('Recovery recorded'); reload(); }, { subId: b.readAttribute('data-id') }); }); }); } }).render(c.subrogation);
        new Grid(panel.down('.ag'), [Cols.ts('ts', 'When'), Cols.text('act_type', 'Type'), Cols.text('note', 'Note'), Cols.text('username', 'User')]).render(c.activity);
        panel.down('.lp').observe('click', function(ev) { ev.stop(); Screens.openPolicy(c.policy.policy_id, c.policy.policy_no); });
        panel.down('.rf').observe('click', reload);
        panel.down('.rs').observe('click', function() { Modal.form('Set reserve', '<div class="row"><label>Current</label>' + Fmt.money(c.total_reserve) + '</div><div class="row"><label>New reserve</label><input type="text" name="amount" class="w-m" /></div><div class="row"><label>Reason</label><input type="text" name="reason" class="w-l" /></div>', 'Save', 'claim.reserve', function() { UI.toast('Reserve updated'); reload(); }, { id: id }); });
        panel.down('.pr').observe('click', function() { Modal.form('Request payment', '<div class="row"><label>Remaining reserve</label>' + Fmt.money(remaining) + '</div><div class="row"><label>Payee</label><input type="text" name="payee" class="w-l" /></div><div class="row"><label>Type</label><select name="payType"><option>INDEMNITY</option><option>EXPENSE</option><option>MEDICAL</option></select></div><div class="row"><label>Amount</label><input type="text" name="amount" class="w-m" /></div>', 'Request', 'claim.pay.request', function(d) { UI.toast('Payment ' + d.status); reload(); }, { id: id }); });
        panel.down('.st').observe('click', function() { Modal.form('Change claim status', '<div class="row"><label>Current</label>' + Fmt.tag(c.status) + '</div><div class="row"><label>New status</label><select name="status"><option>INVESTIGATING</option><option>APPROVED</option><option>DENIED</option><option>SETTLED</option><option>CLOSED</option><option>REOPENED</option></select></div><div class="row"><label>Reason</label><input type="text" name="reason" class="w-l" /></div>', 'Apply', 'claim.status', function() { UI.toast('Status changed'); reload(); }, { id: id }); });
        panel.down('.as').observe('click', function() { Api.call('claim.adjusters', {}, function(rows) { Modal.form('Assign adjuster', '<div class="row"><label>Adjuster</label><select name="adjuster">' + UI.options(rows, 'username', function(r) { return r.username + ' - ' + r.full_name + ' (' + r.open_claims + ' open)'; }) + '</select></div>', 'Assign', 'claim.assign', function() { UI.toast('Assigned'); reload(); }, { id: id }); }); });
        panel.down('.nt').observe('click', function() { Modal.form('Add note', '<div class="row"><label>Note</label><textarea name="note"></textarea></div>', 'Add', 'claim.note', reload, { id: id }); });
        panel.down('.fr').observe('click', function() { Modal.form('Fraud / SIU review', '<div class="row"><label>Decision</label><select name="decision"><option>FLAGGED</option><option>CLEARED</option><option>CONFIRMED</option></select></div><div class="row"><label>Note</label><input type="text" name="note" class="w-l" /></div>', 'Save', 'claim.fraud', function() { UI.toast('SIU status updated'); reload(); }, { id: id }); });
        panel.down('.sb').observe('click', function() { Modal.form('Open subrogation', '<div class="row"><label>Responsible party</label><input type="text" name="party" class="w-l" /></div><div class="row"><label>Amount sought</label><input type="text" name="amount" class="w-m" /></div><div class="row"><label>Note</label><input type="text" name="note" class="w-l" /></div>', 'Open', 'claim.subro.add', function() { UI.toast('Subrogation opened'); reload(); }, { id: id }); });
        panel.down('.dg').observe('click', function() { Screens.addDiary('CLAIM', id); });
        panel.down('.dc').observe('click', function() { Screens.documents('CLAIM', id, c.claim_no); });
    }, { onError: function(e) { panel.update(UI.msg('error', e.message)); } });
};

Screens.paymentQueue = function(panel) {
    panel.update('<h2>Claim Payment Approvals</h2><div class="toolbar"><button class="btn rl">Refresh</button></div><div class="res"></div>');
    var grid = new Grid(panel.down('.res'), [Cols.text('claim_no', 'Claim'), Cols.text('payee', 'Payee'), Cols.text('pay_type', 'Type'), Cols.money('amount', 'Amount'), Cols.tag('status', 'Status'), Cols.text('requested_by', 'Requested by'),
        { key: 'pay_id', title: '', fmt: function(v, r) {
            var b = '';
            if (r.status === 'PENDING' && Session.has('CLAIM_PAY_APPROVE')) { b += '<button class="btn small a" data-id="' + v + '" data-d="approve">Approve</button><button class="btn small a danger" data-id="' + v + '" data-d="reject">Reject</button>'; }
            if (r.status === 'APPROVED' && Session.has('CLAIM_PAY')) { b += '<button class="btn small i" data-id="' + v + '">Issue</button>'; }
            return b; } }],
        { empty: 'Nothing awaiting approval or issue.', afterRender: function(cn) {
            cn.select('.a').each(function(b) { b.observe('click', function() { Api.call('claim.pay.approve', { payId: b.readAttribute('data-id'), decision: b.readAttribute('data-d') }, function() { UI.toast('Recorded'); load(); }, { button: b }); }); });
            cn.select('.i').each(function(b) { b.observe('click', function() { Api.call('claim.pay.issue', { payId: b.readAttribute('data-id') }, function(d) { UI.toast('Issued, check ' + d.check_no); load(); }, { button: b }); }); }); } });
    var load = function() { Api.call('claim.pay.pending', {}, function(rows) { grid.render(rows); }); };
    panel.down('.rl').observe('click', load); load();
};

// ---------------------------------------------------------------- documents, diary, tasks, notifications

Screens.documents = function(type, id, label) {
    Workspace.open('docs', 'Documents ' + label, function(panel) {
        panel.update('<h2>Documents - ' + UI.esc(label) + '</h2><fieldset><legend>Upload (pdf, txt, png, jpg, csv; max 2 MB)</legend><div class="row"><input type="file" class="fl" /> <input type="text" class="ds w-l" placeholder="Description" /> <button class="btn primary up">Upload</button></div>' +
            '<div class="msg error er" style="display:none"></div></fieldset><div class="res"></div>');
        var grid = new Grid(panel.down('.res'), [Cols.text('file_name', 'File'), Cols.text('mime', 'Type'), { key: 'size_bytes', title: 'Bytes', cls: 'num' }, Cols.text('description', 'Description'), Cols.text('uploaded_by', 'By'), Cols.ts('ts', 'Uploaded'),
            { key: 'doc_id', title: '', fmt: function(v) { return '<a href="' + Api.downloadUrl('doc', { id: v }) + '">Download</a>'; } }], { empty: 'No documents.' });
        var load = function() { Api.call('doc.list', { entityType: type, entityId: id }, function(rows) { grid.render(rows); }); };
        panel.down('.up').observe('click', function(ev) {
            var f = panel.down('.fl').files ? panel.down('.fl').files[0] : null, er = panel.down('.er'); er.hide();
            if (!f) { er.update('Choose a file first').show(); return; }
            var rd = new FileReader();
            rd.onload = function() {
                var b64 = String(rd.result).split(',')[1] || '';
                new Ajax.Request('upload', { method: 'post', requestHeaders: { 'X-Session': Session.token },
                    parameters: { entityType: type, entityId: id, fileName: f.name, mime: f.type, description: panel.down('.ds').value, data: b64 },
                    onSuccess: function() { UI.toast('Uploaded'); panel.down('.fl').value = ''; load(); },
                    onFailure: function(t) { er.update(UI.esc(t.responseJSON ? t.responseJSON.message : 'Upload failed')).show(); } });
            };
            rd.readAsDataURL(f);
        });
        load();
    }, type + id);
};

Screens.addDiary = function(type, id) {
    Modal.form('Add diary entry', '<div class="row"><label>Date</label><input type="text" name="diaryDate" class="w-s" value="' + Fmt.today(7) + '" /></div><div class="row"><label>Note</label><textarea name="note"></textarea></div>', 'Save', 'diary.add', function() { UI.toast('Diary saved'); }, { entityType: type, entityId: id });
};

Screens.diaryManager = function(panel) {
    panel.update('<h2>Diary Manager</h2><div class="res"></div>');
    var grid = new Grid(panel.down('.res'), [Cols.date('diary_date', 'Date'), Cols.text('entity_type', 'Entity'), { key: 'entity_id', title: 'Id', cls: 'num' }, Cols.text('note', 'Note'), Cols.tag('status', 'Status'),
        { key: 'diary_id', title: '', fmt: function(v, r) { return r.status === 'OPEN' ? '<button class="btn small dn" data-id="' + v + '">Done</button>' : ''; } }],
        { empty: 'No diary entries.', afterRender: function(c) { c.select('.dn').each(function(b) { b.observe('click', function() { Api.call('diary.close', { id: b.readAttribute('data-id') }, load, { button: b }); }); }); } });
    var load = function() { Api.call('diary.list', {}, function(rows) { grid.render(rows); }); };
    load();
};

Screens.taskQueue = function(panel) {
    var canAll = Session.has('TASK_ALL');
    panel.update('<h2>My Tasks</h2><div class="toolbar"><button class="btn nw">New task...</button> <select class="st"><option>OPEN</option><option>DONE</option></select>' + (canAll ? ' <label><input type="checkbox" class="all" /> all users</label>' : '') + ' <button class="btn rl">Refresh</button></div><div class="res"></div>');
    var grid = new Grid(panel.down('.res'), [Cols.date('due_date', 'Due'), Cols.text('title', 'Title'), Cols.text('description', 'Description'), Cols.text('assigned_to', 'Assigned to'), Cols.tag('priority', 'Priority'),
        { key: 'overdue', title: 'Overdue', fmt: function(v) { return v ? '<span class="tag FAIL">Overdue</span>' : ''; } },
        { key: 'task_id', title: '', fmt: function(v, r) { return r.status === 'OPEN' ? '<button class="btn small dn" data-id="' + v + '">Complete</button>' : ''; } }],
        { empty: 'No tasks.', afterRender: function(c) { c.select('.dn').each(function(b) { b.observe('click', function() { Api.call('task.done', { id: b.readAttribute('data-id') }, function() { UI.toast('Task completed'); load(); }, { button: b }); }); }); } });
    var load = function() { var all = panel.down('.all'); Api.call('task.list', { status: panel.down('.st').value, all: all && all.checked ? 'true' : 'false' }, function(rows) { grid.render(rows); }); };
    panel.down('.rl').observe('click', load); panel.down('.st').observe('change', load);
    if (canAll) { panel.down('.all').observe('click', load); }
    panel.down('.nw').observe('click', function() { Modal.form('New task', '<div class="row"><label>Title</label><input type="text" name="title" class="w-l" /></div><div class="row"><label>Assign to</label><input type="text" name="assignedTo" class="w-m" value="' + UI.esc(Session.user) + '" /></div><div class="row"><label>Due date</label><input type="text" name="dueDate" class="w-s" value="' + Fmt.today(3) + '" /></div><div class="row"><label>Priority</label><select name="priority"><option>MEDIUM</option><option>HIGH</option><option>LOW</option></select></div><div class="row"><label>Description</label><textarea name="description"></textarea></div>', 'Create', 'task.create', function() { UI.toast('Task created'); load(); }); });
    load();
};

Screens.notifications = function(panel) {
    panel.update('<h2>Notification Center</h2><div class="toolbar"><button class="btn mr">Mark all read</button> <button class="btn rl">Refresh</button></div><div class="res"></div>');
    var grid = new Grid(panel.down('.res'), [Cols.ts('ts', 'When'), Cols.text('message', 'Message'), { key: 'read_flag', title: 'State', fmt: function(v) { return v ? 'Read' : '<b>Unread</b>'; } }], { empty: 'No notifications.' });
    var load = function() { Api.call('notify.list', {}, function(d) { grid.render(d.items); App.setUnread(d.unread); }); };
    panel.down('.mr').observe('click', function() { Api.call('notify.read', {}, load); }); panel.down('.rl').observe('click', load);
    load();
};
