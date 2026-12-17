/* screens-policy.js - customers, properties, quotes, policies, underwriting, reinsurance. */
var LOOKUPS = { cache: {}, load: function(type, cb) {
    if (this.cache[type]) { cb(this.cache[type]); return; }
    Api.call('lookup.list', { type: type }, function(rows) { LOOKUPS.cache[type] = rows; cb(rows); }, { silent: true });
} };

var Screens = Screens || {};

var CustomerFields =
    '<div class="row"><label>First name <span class="req">*</span></label><input type="text" name="firstName" class="w-m" maxlength="40" /></div>' +
    '<div class="row"><label>Last name <span class="req">*</span></label><input type="text" name="lastName" class="w-m" maxlength="40" /></div>' +
    '<div class="row"><label>Date of birth</label><input type="text" name="dob" class="w-s" placeholder="yyyy-mm-dd" /></div>' +
    '<div class="row"><label>Email</label><input type="text" name="email" class="w-l" maxlength="120" /></div>' +
    '<div class="row"><label>Phone</label><input type="text" name="phone" class="w-m" maxlength="20" /></div>' +
    '<div class="row"><label>Address</label><input type="text" name="addr1" class="w-l" maxlength="80" /></div>' +
    '<div class="row"><label>City / State / ZIP</label><input type="text" name="city" class="w-m" maxlength="40" /> <input type="text" name="state" class="w-s" maxlength="2" style="width:30px" /> <input type="text" name="zip" class="w-s" maxlength="10" /></div>';

Screens.customerSearch = function(panel) {
    SearchScreen.build(panel, {
        title: 'Customer Search', action: 'customer.search',
        form: '<div class="row"><label>Last name</label><input type="text" name="lastName" class="w-m" /> <label style="width:auto;margin-left:12px">First name</label> <input type="text" name="firstName" class="w-m" /></div>' +
              '<div class="row"><label>Customer #</label><input type="text" name="custNo" class="w-m" /> <label style="width:auto;margin-left:12px">ZIP</label> <input type="text" name="zip" class="w-s" /> <label style="width:auto;margin-left:12px">Email</label> <input type="text" name="email" class="w-m" /></div>',
        extraButtons: '<button type="button" class="btn nw">New customer...</button>',
        columns: [Cols.text('cust_no', 'Customer #'), Cols.text('last_name', 'Last name'), Cols.text('first_name', 'First name'), Cols.text('city', 'City'), Cols.text('state', 'St'),
            Cols.text('zip', 'ZIP'), Cols.text('email', 'Email'), { key: 'policies', title: 'Policies', cls: 'num' }, Cols.tag('status', 'Status')],
        onRow: function(r) { Screens.openCustomer(r.customer_id, r.last_name + ', ' + r.first_name); }
    });
    var nb = panel.down('.nw');
    if (nb) { nb.observe('click', function() { Screens.newCustomer(); }); }
};

Screens.newCustomer = function(done) {
    Modal.form('New Customer', CustomerFields, 'Save', 'customer.create', function(d) {
        UI.toast('Customer ' + d.cust_no + ' created');
        Screens.openCustomer(d.customer_id, d.cust_no);
        if (done) { done(d); }
    });
    // duplicate warning: the server answers CONFLICT with a message; offer a forced retry on second click
    var btn = $('modal-btn-0');
    var orig = btn.onclick;
    btn.stopObserving('click');
    btn.observe('click', function() {
        var p = UI.read('modal-form');
        Api.call('customer.create', p, function(d) {
            Modal.close(); UI.toast('Customer ' + d.cust_no + ' created'); Screens.openCustomer(d.customer_id, d.cust_no);
        }, { button: btn, onError: function(e) {
            if (e.code === 'CONFLICT') {
                Modal.error(e.message + ' Click Save again to create anyway.');
                $('modal-form').insert('<input type="hidden" name="force" value="true" />');
            } else { Modal.error(e.message); }
        } });
    });
};

Screens.openCustomer = function(id, title) {
    Workspace.open('cust', 'Customer ' + title, function(panel) { Screens.renderCustomer(panel, id); }, id);
};

Screens.renderCustomer = function(panel, id) {
    panel.update('<div class="empty">Loading...</div>');
    Api.call('customer.get', { id: id }, function(c) {
        var h = '<h2>' + UI.esc(c.first_name + ' ' + c.last_name) + ' <span class="small">' + UI.esc(c.cust_no) + '</span> ' + Fmt.tag(c.status) + '</h2>' +
            '<table class="kv"><tr><td class="k">Address</td><td>' + UI.esc((c.addr1 || '') + ', ' + (c.city || '') + ' ' + (c.state || '') + ' ' + (c.zip || '')) + '</td><td class="k">Email</td><td>' + UI.esc(c.email) + '</td></tr>' +
            '<tr><td class="k">Phone</td><td>' + UI.esc(c.phone) + '</td><td class="k">Date of birth</td><td>' + Fmt.date(c.dob) + '</td></tr></table>' +
            '<div class="toolbar"><button class="btn ed">Edit</button><button class="btn pa">Add property...</button><button class="btn nq">New quote...</button><button class="btn fn">Report claim...</button></div>' +
            '<h3>Properties</h3><div class="pg"></div><h3>Policies</h3><div class="polg"></div><h3>Claims</h3><div class="clg"></div><h3>Recent history</h3><div class="hg"></div>';
        panel.update(h);
        new Grid(panel.down('.pg'), [Cols.text('addr1', 'Address'), Cols.text('city', 'City'), Cols.text('state', 'St'), Cols.text('year_built', 'Built'), { key: 'sq_ft', title: 'Sq ft', cls: 'num' },
            Cols.text('construction', 'Construction'), Cols.text('roof_type', 'Roof'), { key: 'protection_class', title: 'PC', cls: 'num' }, Cols.money('dwelling_value', 'Dwelling value'),
            { key: 'alarm', title: 'Alarm', fmt: Fmt.bool }], { empty: 'No properties yet.',
            onRow: function(r) { Screens.propertyHistory(r.property_id); } }).render(c.properties);
        new Grid(panel.down('.polg'), [Cols.text('policy_no', 'Policy #'), Cols.text('policy_type', 'Type'), Cols.tag('status', 'Status'), Cols.date('eff_date', 'Effective'), Cols.date('exp_date', 'Expires'), Cols.money('total_premium', 'Premium')],
            { empty: 'No policies.', onRow: function(r) { Screens.openPolicy(r.policy_id, r.policy_no); } }).render(c.policies);
        new Grid(panel.down('.clg'), [Cols.text('claim_no', 'Claim #'), Cols.text('loss_type', 'Loss'), Cols.date('loss_date', 'Loss date'), Cols.tag('status', 'Status'), Cols.money('total_paid', 'Paid')],
            { empty: 'No claims.', onRow: function(r) { Screens.openClaim(r.claim_id, r.claim_no); } }).render(c.claims);
        new Grid(panel.down('.hg'), [Cols.ts('ts', 'When'), Cols.text('action', 'Action'), Cols.tag('outcome', 'Outcome'), Cols.text('username', 'User'), Cols.text('detail', 'Detail')], { empty: 'No history.' }).render(c.history);
        var reload = function() { Screens.renderCustomer(panel, id); };
        panel.down('.ed').observe('click', function() {
            Modal.form('Edit Customer', CustomerFields + '<div class="row"><label>Status</label><select name="status"><option>ACTIVE</option><option>INACTIVE</option></select></div>', 'Save', 'customer.update', reload, { id: id });
            var f = $('modal-form');
            ['firstName:first_name', 'lastName:last_name', 'dob:dob', 'email:email', 'phone:phone', 'addr1:addr1', 'city:city', 'state:state', 'zip:zip', 'status:status'].each(function(pair) {
                var kv = pair.split(':'); var el = f.down('[name=' + kv[0] + ']'); if (el) { el.value = c[kv[1]] ? String(c[kv[1]]) : ''; }
            });
            f.down('[name=dob]').value = Fmt.date(c.dob);
        });
        panel.down('.pa').observe('click', function() { Screens.addProperty(id, reload); });
        panel.down('.nq').observe('click', function() { Screens.newQuote(id, c.first_name + ' ' + c.last_name); });
        panel.down('.fn').observe('click', function() { Screens.fnolForCustomer(c); });
    }, { onError: function(e) { panel.update(UI.msg('error', e.message)); } });
};

Screens.addProperty = function(customerId, done) {
    LOOKUPS.load('CONSTRUCTION', function(cons) { LOOKUPS.load('ROOF', function(roofs) { LOOKUPS.load('PROP_TYPE', function(types) {
        var f = '<div class="row"><label>Address <span class="req">*</span></label><input type="text" name="addr1" class="w-l" maxlength="80" /></div>' +
            '<div class="row"><label>City / State / ZIP <span class="req">*</span></label><input type="text" name="city" class="w-m" /> <input type="text" name="state" style="width:30px" maxlength="2" /> <input type="text" name="zip" class="w-s" /></div>' +
            '<div class="row"><label>Type</label><select name="propType">' + UI.options(types, 'code', 'label') + '</select></div>' +
            '<div class="row"><label>Year built <span class="req">*</span></label><input type="text" name="yearBuilt" class="w-s" /> <label style="width:auto;margin-left:10px">Sq ft</label> <input type="text" name="sqFt" class="w-s" /> <label style="width:auto;margin-left:10px">Stories</label> <input type="text" name="stories" style="width:30px" value="1" /></div>' +
            '<div class="row"><label>Construction</label><select name="construction">' + UI.options(cons, 'code', 'label') + '</select> <label style="width:auto;margin-left:10px">Roof</label> <select name="roofType">' + UI.options(roofs, 'code', 'label') + '</select></div>' +
            '<div class="row"><label>Protection class</label><input type="text" name="protectionClass" style="width:30px" value="5" /> <label style="width:auto;margin-left:10px">Flood zone</label> <input type="text" name="floodZone" style="width:40px" value="X" /> <label style="width:auto;margin-left:10px"><input type="checkbox" name="alarm" /> Alarm</label></div>' +
            '<div class="row"><label>Dwelling value <span class="req">*</span></label><input type="text" name="dwellingValue" class="w-m" placeholder="300000.00" /></div>';
        Modal.form('Add Property', f, 'Save', 'property.add', function() { UI.toast('Property saved'); if (done) { done(); } }, { customerId: customerId });
    }); }); });
};

Screens.propertyHistory = function(pid) {
    Api.call('property.history', { id: pid }, function(d) {
        var body = '<div class="pol"></div><h3>Claims at this location</h3><div class="cl"></div>';
        Modal.open('Property history - ' + d.property.addr1, body, [{ label: 'Close', handler: Modal.close }]);
        new Grid($('modal').down('.pol'), [Cols.text('policy_no', 'Policy'), Cols.text('policy_type', 'Type'), Cols.tag('status', 'Status'), Cols.date('eff_date', 'Effective'), Cols.date('exp_date', 'Expires')], { empty: 'No policies at this location.' }).render(d.policies);
        new Grid($('modal').down('.cl'), [Cols.text('claim_no', 'Claim'), Cols.text('loss_type', 'Loss'), Cols.date('loss_date', 'Date'), Cols.tag('status', 'Status'), Cols.money('total_paid', 'Paid')], { empty: 'No claims.' }).render(d.claims);
    });
};

// ---------------------------------------------------------------- policy search / view

Screens.policySearch = function(panel) {
    SearchScreen.build(panel, {
        title: 'Policy Search', action: 'policy.search',
        form: '<div class="row"><label>Policy #</label><input type="text" name="policyNo" class="w-m" /> <label style="width:auto;margin-left:12px">Insured last name</label> <input type="text" name="lastName" class="w-m" /></div>' +
              '<div class="row"><label>Status</label><select name="status"><option value=""></option><option>QUOTE</option><option>REFERRED</option><option>DECLINED</option><option>ACTIVE</option><option>CANCELLED</option><option>EXPIRED</option><option>RENEWED</option></select> ' +
              '<label style="width:auto;margin-left:12px">Type</label> <select name="type"><option value=""></option><option>HO3</option><option>HO5</option><option>HO6</option><option>DP3</option></select> ' +
              '<label style="width:auto;margin-left:12px">Expires from</label> <input type="text" name="expFrom" class="w-s" placeholder="yyyy-mm-dd" /> <label style="width:auto">to</label> <input type="text" name="expTo" class="w-s" placeholder="yyyy-mm-dd" /></div>',
        columns: [Cols.text('policy_no', 'Policy #'), Cols.text('policy_type', 'Type'), Cols.tag('status', 'Status'), Cols.text('insured', 'Insured'), Cols.text('location', 'Location'),
            Cols.date('eff_date', 'Effective'), Cols.date('exp_date', 'Expires'), Cols.money('total_premium', 'Total premium')],
        onRow: function(r) { Screens.openPolicy(r.policy_id, r.policy_no); }
    });
};

Screens.openPolicy = function(id, no) {
    Workspace.open('pol', 'Policy ' + no, function(panel) { Screens.renderPolicy(panel, id); }, id);
};

Screens.renderPolicy = function(panel, id) {
    panel.update('<div class="empty">Loading...</div>');
    Api.call('policy.get', { id: id }, function(p) {
        var st = p.status, reload = function() { Screens.renderPolicy(panel, id); };
        var bal = p.balance;
        var h = '<h2>Policy ' + UI.esc(p.policy_no) + ' ' + Fmt.tag(st) + ' <span class="small">' + UI.esc(p.policy_type) + '</span></h2>' +
            '<table class="kv"><tr><td class="k">Insured</td><td><a href="#" class="lc">' + UI.esc(p.customer.first_name + ' ' + p.customer.last_name) + '</a> (' + UI.esc(p.customer.cust_no) + ')</td><td class="k">Term</td><td>' + Fmt.date(p.eff_date) + ' to ' + Fmt.date(p.exp_date) + ' (' + p.term_months + ' mo)</td></tr>' +
            '<tr><td class="k">Location</td><td>' + UI.esc(p.property.addr1 + ', ' + p.property.city + ' ' + p.property.state) + '</td><td class="k">Agent</td><td>' + (p.agent ? UI.esc(p.agent.name) : '(direct)') + '</td></tr>' +
            '<tr><td class="k">Premium / fees / tax</td><td>' + Fmt.money(p.premium) + ' / ' + Fmt.money(p.fees) + ' / ' + Fmt.money(p.taxes) + ' = <b>' + Fmt.money(p.total_premium) + '</b></td><td class="k">Payment plan</td><td>' + UI.esc(p.pay_plan) + '</td></tr>' +
            '<tr><td class="k">Balance</td><td>Billed ' + Fmt.money(bal.billed) + ', received ' + Fmt.money(bal.received) + ', outstanding <b>' + Fmt.money(bal.outstanding) + '</b>, credit ' + Fmt.money(bal.credit) + '</td><td class="k">Prior carrier</td><td>' + UI.esc(p.prior_carrier) + ' (' + p.claim_free_years + ' claim-free yrs)</td></tr>' +
            (p.cancel_date ? '<tr><td class="k">Cancelled</td><td colspan="3">' + Fmt.date(p.cancel_date) + ' - ' + UI.esc(p.cancel_reason) + '</td></tr>' : '') + '</table>' +
            '<div class="toolbar">' +
            (st === 'QUOTE' ? '<button class="btn primary bd">Bind policy</button>' : '') +
            (st === 'ACTIVE' ? '<button class="btn en">Endorse...</button><button class="btn cn danger">Cancel...</button><button class="btn rn">Renew...</button>' : '') +
            (st === 'CANCELLED' ? '<button class="btn ri">Reinstate...</button>' : '') +
            '<button class="btn fn">Report claim...</button><button class="btn bi">Billing...</button><button class="btn lt">Letter...</button><button class="btn dg">Diary...</button><button class="btn dc">Documents</button><button class="btn rf">Refresh</button></div>' +
            '<h3>Coverages</h3><div class="cv"></div><h3>Referrals</h3><div class="rg"></div><h3>Transactions</h3><div class="tg"></div><h3>Invoices</h3><div class="ig"></div><h3>Claims</h3><div class="cg"></div><h3>Letters</h3><div class="lg"></div>';
        panel.update(h);
        new Grid(panel.down('.cv'), [Cols.text('cov_code', 'Code'), Cols.text('description', 'Coverage'), Cols.money('limit_amt', 'Limit'), Cols.money('deductible', 'Deductible'), Cols.money('premium', 'Premium')]).render(p.coverages);
        new Grid(panel.down('.rg'), [Cols.tag('status', 'Status'), Cols.text('reason', 'Reason'), Cols.text('requested_by', 'By'), Cols.text('decided_by', 'Decided by'), Cols.text('decision_note', 'Note')], { empty: 'No referrals.' }).render(p.referrals);
        new Grid(panel.down('.tg'), [Cols.ts('ts', 'When'), Cols.text('txn_type', 'Type'), Cols.date('eff_date', 'Effective'), Cols.money('premium_change', 'Premium change'), Cols.text('description', 'Description'), Cols.text('created_by', 'User')]).render(p.transactions);
        new Grid(panel.down('.ig'), [Cols.text('inv_no', 'Invoice'), Cols.date('due_date', 'Due'), Cols.money('amount', 'Amount'), Cols.money('paid_amount', 'Paid'), Cols.money('late_fee', 'Late fee'), Cols.tag('status', 'Status')], { empty: 'No invoices.' }).render(p.invoices);
        new Grid(panel.down('.cg'), [Cols.text('claim_no', 'Claim'), Cols.text('loss_type', 'Loss'), Cols.date('loss_date', 'Date'), Cols.tag('status', 'Status'), Cols.money('total_paid', 'Paid')],
            { empty: 'No claims.', onRow: function(r) { Screens.openClaim(r.claim_id, r.claim_no); } }).render(p.claims);
        var lg = new Grid(panel.down('.lg'), [Cols.ts('ts', 'When'), Cols.text('tmpl_code', 'Template'), Cols.text('subject', 'Subject'), Cols.text('created_by', 'By')], { empty: 'No letters generated.',
            onRow: function(r) { Modal.open(r.subject, '<pre class="letter">' + UI.esc(r.body) + '</pre>', [{ label: 'Print', handler: function() { window.print(); } }, { label: 'Close', handler: Modal.close }]); } });
        Api.call('letter.list', { policyId: id }, function(rows) { lg.render(rows); }, { silent: true });
        panel.down('.lc').observe('click', function(ev) { ev.stop(); Screens.openCustomer(p.customer.customer_id, p.customer.cust_no); });
        panel.down('.rf').observe('click', reload);
        var on = function(sel, fn) { var b = panel.down(sel); if (b) { b.observe('click', fn); } };
        on('.bd', function(ev) { Modal.confirm('Bind policy', 'Bind ' + p.policy_no + ' and generate the ' + p.pay_plan + ' invoices?', 'Bind', 'policy.bind', { id: id }, function(d) { UI.toast('Policy bound, ' + d.invoices + ' invoice(s) created'); reload(); }); });
        on('.en', function() {
            var opts = UI.options(p.coverages, 'cov_code', 'cov_code');
            Modal.form('Endorse ' + p.policy_no, '<div class="row"><label>Coverage</label><select name="covCode">' + opts + '</select></div><div class="row"><label>New limit</label><input type="text" name="newLimit" class="w-m" /></div>' +
                '<div class="row"><label>Effective</label><input type="text" name="effDate" class="w-s" value="' + Fmt.today(0) + '" /></div><div class="row"><label>Reason</label><input type="text" name="reason" class="w-l" /></div>', 'Endorse', 'policy.endorse',
                function(d) { UI.toast('Premium change ' + Fmt.money(d.premiumChange)); reload(); }, { id: id });
        });
        on('.cn', function() {
            LOOKUPS.load('CANCEL_REASON', function(rs) {
                Modal.form('Cancel ' + p.policy_no, '<div class="row"><label>Cancel date</label><input type="text" name="cancelDate" class="w-s" value="' + Fmt.today(0) + '" /></div><div class="row"><label>Reason</label><select name="reason">' + UI.options(rs, 'label', 'label') + '</select></div>' +
                    '<p class="small">Return premium is pro-rata and limited to money actually received. Open claims need a supervisor override.</p>', 'Cancel policy', 'policy.cancel',
                    function(d) { UI.toast('Cancelled. Unearned ' + Fmt.money(d.unearned) + ', refund requested ' + Fmt.money(d.refund)); reload(); }, { id: id });
            });
        });
        on('.ri', function() { Modal.form('Reinstate ' + p.policy_no, '<div class="row"><label>Reason</label><input type="text" name="reason" class="w-l" /></div>', 'Reinstate', 'policy.reinstate', function() { UI.toast('Policy reinstated'); reload(); }, { id: id }); });
        on('.rn', function() { Modal.confirm('Renew policy', 'Create a renewal quote for ' + p.policy_no + ' using current rates?', 'Create renewal', 'policy.renew', { id: id }, function(d) { UI.toast('Renewal ' + d.policy_no + ' quoted at ' + Fmt.money(d.total)); Screens.openPolicy(d.policy_id, d.policy_no); }); });
        on('.fn', function() { Screens.fnol(p); });
        on('.bi', function() { Screens.openBilling(p.policy_no); });
        on('.lt', function() { Screens.letter(p); });
        on('.dg', function() { Screens.addDiary('POLICY', id); });
        on('.dc', function() { Screens.documents('POLICY', id, p.policy_no); });
    }, { onError: function(e) { panel.update(UI.msg('error', e.message)); } });
};

Screens.letter = function(p) {
    Api.call('letter.templates', {}, function(ts) {
        Modal.form('Generate letter', '<div class="row"><label>Template</label><select name="template">' + UI.options(ts, 'tmpl_code', 'name') + '</select></div>', 'Generate', 'letter.generate',
            function(d) { Modal.open(d.subject, '<pre class="letter">' + UI.esc(d.body) + '</pre>', [{ label: 'Print', handler: function() { window.print(); } }, { label: 'Close', handler: Modal.close }]); }, { policyId: p.policy_id });
    });
};

// ---------------------------------------------------------------- quote worksheet

Screens.newQuote = function(presetCustomerId, presetName) {
    Workspace.open('quote', 'New Quote', function(panel) { Screens.renderQuote(panel, presetCustomerId, presetName); }, 'q' + (presetCustomerId || ''));
};

Screens.renderQuote = function(panel, presetCust, presetName) {
    var state = { customerId: presetCust || null, propertyId: null, covs: [], saved: null };
    Api.call('policy.coverages', {}, function(covs) { Api.call('policy.agents', {}, function(agents) {
        state.covs = covs;
        var h = '<h2>New Policy Quote</h2><div class="msg error qerr" style="display:none"></div>' +
            '<fieldset><legend>Policy Information</legend>' +
            '<div class="row"><label>Customer</label><span class="cn small">' + (presetName ? UI.esc(presetName) : '(none selected)') + '</span> <button type="button" class="btn small pc">Select...</button></div>' +
            '<div class="row"><label>Property</label><select class="pp" style="min-width:300px"></select> <button type="button" class="btn small np">New property...</button></div>' +
            '<div class="row"><label>Type</label><select name="type"><option>HO3</option><option>HO5</option><option>HO6</option><option>DP3</option></select> ' +
            '<label style="width:auto;margin-left:12px">Effective</label> <input type="text" name="effDate" class="w-s" value="' + Fmt.today(1) + '" /> ' +
            '<label style="width:auto;margin-left:12px">Term</label> <select name="term"><option>12</option><option>6</option></select> ' +
            '<label style="width:auto;margin-left:12px">Payment</label> <select name="payPlan"><option>ANNUAL</option><option>SEMI</option><option>QUARTERLY</option><option>MONTHLY</option></select></div>' +
            '<div class="row"><label>Agent</label><select name="agentId">' + UI.options(agents, 'agent_id', function(a) { return a.agent_code + ' - ' + a.name; }, '(direct)') + '</select></div></fieldset>' +
            '<fieldset><legend>Prior Insurance</legend><div class="row"><label>Carrier</label><input type="text" name="priorCarrier" class="w-m" /> <label style="width:auto;margin-left:12px">Claim-free years</label> <input type="text" name="claimFreeYears" class="w-s" value="0" /></div></fieldset>' +
            '<fieldset><legend>Coverages</legend><table class="grid"><thead><tr><th>Sel</th><th>Code</th><th>Coverage</th><th class="num">Limit</th><th class="num">Deductible</th><th class="num">Premium</th></tr></thead><tbody class="cvb">';
        covs.each(function(c) {
            h += '<tr data-code="' + UI.esc(c.cov_code) + '"><td><input type="checkbox" class="sel" ' + (c.required ? 'checked="checked" disabled="disabled"' : '') + ' /></td><td>' + UI.esc(c.cov_code) + '</td><td>' + UI.esc(c.description) + '</td>' +
                '<td class="num"><input type="text" class="lim w-m" value="' + UI.esc(c.default_limit) + '" style="text-align:right" /></td><td class="num"><input type="text" class="ded w-s" value="' + UI.esc(c.default_ded) + '" style="text-align:right" /></td><td class="num prem"></td></tr>';
        });
        h += '</tbody></table></fieldset><div class="cols"><fieldset class="col" style="min-width:300px"><legend>Premium Summary</legend><table class="kv"><tr><td class="k">Premium</td><td class="num sp">$0.00</td></tr><tr><td class="k">Fees</td><td class="sf">$0.00</td></tr><tr><td class="k">Taxes</td><td class="st">$0.00</td></tr><tr><td class="k"><b>Total</b></td><td><b class="stt">$0.00</b></td></tr></table></fieldset>' +
            '<fieldset class="col" style="min-width:300px"><legend>Rating factors / underwriting</legend><div class="fx small">Calculate to see factors.</div></fieldset></div>' +
            '<div class="toolbar"><button class="btn calc">Calculate</button><button class="btn primary sv">Save quote</button><button class="btn bd" disabled="disabled">Bind</button><button class="btn cl">Close</button></div>';
        panel.update(h);
        var err = panel.down('.qerr');
        var showErr = function(e) { err.update(UI.esc(e.message)).show(); };
        var params = function() {
            var p = { customerId: state.customerId, propertyId: panel.down('.pp').value, claimFreeYears: panel.down('[name=claimFreeYears]').value };
            ['type', 'effDate', 'term', 'payPlan', 'agentId', 'priorCarrier'].each(function(n) { p[n] = panel.down('[name=' + n + ']').value; });
            panel.select('.cvb tr').each(function(tr) {
                var code = tr.readAttribute('data-code');
                p['cov_' + code + '_sel'] = tr.down('.sel').checked ? 'true' : 'false';
                p['cov_' + code + '_limit'] = tr.down('.lim').value;
                p['cov_' + code + '_ded'] = tr.down('.ded').value;
            });
            return p;
        };
        var loadProps = function() {
            if (!state.customerId) { return; }
            Api.call('property.list', { customerId: state.customerId }, function(rows) {
                panel.down('.pp').update(UI.options(rows, 'property_id', function(r) { return r.addr1 + ', ' + r.city + ' ' + r.state + ' (' + Fmt.money(r.dwelling_value) + ')'; }));
                state.propRows = rows;
                if (rows.length) { var d = panel.down('tr[data-code=DWELLING] .lim'); d.value = rows[0].dwelling_value; }
            }, { silent: true });
        };
        panel.down('.pp').observe('change', function() {
            var r = (state.propRows || []).find(function(x) { return String(x.property_id) === panel.down('.pp').value; });
            if (r) { panel.down('tr[data-code=DWELLING] .lim').value = r.dwelling_value; }
        });
        if (state.customerId) { loadProps(); }
        panel.down('.pc').observe('click', function() {
            Modal.open('Select customer', '<form class="msf" action="#"><input type="text" name="lastName" class="w-m" placeholder="Last name" /> <button class="btn primary" type="submit">Find</button></form><div class="mres"></div>', [{ label: 'Close', handler: Modal.close }]);
            var g = new Grid($('modal').down('.mres'), [Cols.text('cust_no', 'Customer #'), Cols.text('last_name', 'Last'), Cols.text('first_name', 'First'), Cols.text('city', 'City')], {
                onRow: function(r) { state.customerId = r.customer_id; panel.down('.cn').update(UI.esc(r.first_name + ' ' + r.last_name)); Modal.close(); loadProps(); } });
            $('modal').down('.msf').observe('submit', function(ev) { ev.stop(); Api.call('customer.search', { lastName: $('modal').down('[name=lastName]').value, limit: 25 }, function(rows) { g.render(rows); }); });
        });
        panel.down('.np').observe('click', function() { if (!state.customerId) { showErr({ message: 'Select a customer first' }); return; } Screens.addProperty(state.customerId, loadProps); });
        var applyResult = function(d) {
            panel.down('.sp').update(Fmt.money(d.premium)); panel.down('.sf').update(Fmt.money(d.fees)); panel.down('.st').update(Fmt.money(d.taxes)); panel.down('.stt').update(Fmt.money(d.total));
            d.lines.each(function(l) { var tr = panel.down('tr[data-code=' + l.cov_code + '] .prem'); if (tr) { tr.update(Fmt.money(l.premium)); } });
            var fx = '<table class="kv">'; d.factors.each(function(f) { fx += '<tr><td>' + UI.esc(f.name) + '</td><td class="num">' + UI.esc(f.factor) + '</td></tr>'; }); fx += '</table>';
            if (d.moratorium) { fx += UI.msg('error', 'Binding moratorium: ' + d.moratorium); }
            if (d.referralReasons && d.referralReasons.length) { fx += UI.msg('warn', 'Will be referred to underwriting: ' + d.referralReasons.join('; ')); }
            panel.down('.fx').update(fx);
        };
        panel.down('.calc').observe('click', function(ev) {
            err.hide();
            if (!state.customerId) { showErr({ message: 'Select a customer first' }); return; }
            Api.call('quote.rate', params(), applyResult, { button: ev.element(), onError: showErr });
        });
        panel.down('.sv').observe('click', function(ev) {
            err.hide();
            if (!state.customerId) { showErr({ message: 'Select a customer first' }); return; }
            Api.call('quote.save', params(), function(d) {
                applyResult(d); state.saved = d;
                UI.toast('Quote ' + d.policy_no + ' saved as ' + d.status);
                Workspace.close(Workspace.active);
                Screens.openPolicy(d.policy_id, d.policy_no);
            }, { button: ev.element(), onError: showErr });
        });
        panel.down('.cl').observe('click', function() { Workspace.close(Workspace.active); });
    }); });
};

// ---------------------------------------------------------------- underwriting

Screens.referralQueue = function(panel) {
    panel.update('<h2>Underwriting Referral Queue</h2><div class="toolbar"><select class="st"><option>PENDING</option><option>APPROVED</option><option>DECLINED</option></select> <button class="btn rl">Refresh</button></div><div class="res"></div>');
    var grid = new Grid(panel.down('.res'), [Cols.text('policy_no', 'Policy'), Cols.text('insured', 'Insured'), Cols.text('policy_type', 'Type'), Cols.money('total_premium', 'Premium'), Cols.text('reason', 'Reason'),
        Cols.text('requested_by', 'Raised by'), Cols.ts('requested_at', 'Raised'), Cols.tag('status', 'Status'), { key: 'referral_id', title: '', fmt: function(v, r) {
            return r.status === 'PENDING' && Session.has('UW_DECIDE') ? '<button class="btn small dec" data-id="' + v + '">Decide...</button> ' : '<span class="small">' + UI.esc(r.decided_by) + '</span>'; } }],
        { empty: 'No referrals in this state.', onRow: function(r) { Screens.openPolicy(r.policy_id, r.policy_no); },
          afterRender: function(c) { c.select('.dec').each(function(b) { b.observe('click', function() {
            Modal.form('Underwriting decision', '<div class="row"><label>Decision</label><select name="decision"><option>APPROVED</option><option>DECLINED</option></select></div><div class="row"><label>Note</label><input type="text" name="note" class="w-l" maxlength="200" /></div>',
                'Submit', 'uw.decide', function() { UI.toast('Decision recorded'); load(); }, { id: b.readAttribute('data-id') }); }); }); } });
    var load = function() { Api.call('uw.referrals', { status: panel.down('.st').value }, function(rows) { grid.render(rows); }); };
    panel.down('.rl').observe('click', load); panel.down('.st').observe('change', load);
    load();
};

Screens.rateTables = function(panel) {
    panel.update('<h2>Rate Table Maintenance</h2><div class="msg error er" style="display:none"></div><div class="res"></div>');
    var canEdit = Session.has('UW_RATES');
    var grid = new Grid(panel.down('.res'), [Cols.text('factor_type', 'Factor type'), Cols.text('factor_key', 'Key'),
        { key: 'factor', title: 'Factor', cls: 'num' }, Cols.text('updated_by', 'Updated by'),
        { key: 'factor_key', title: '', fmt: function(v, r) { return canEdit ? '<button class="btn small ed" data-t="' + UI.esc(r.factor_type) + '" data-k="' + UI.esc(v) + '" data-f="' + UI.esc(r.factor) + '">Edit</button>' : ''; } }],
        { afterRender: function(c) { c.select('.ed').each(function(b) { b.observe('click', function() {
            Modal.form('Edit factor ' + b.readAttribute('data-t') + '.' + b.readAttribute('data-k'), '<div class="row"><label>Factor</label><input type="text" name="factor" class="w-s" value="' + b.readAttribute('data-f') + '" /></div><p class="small">Allowed range 0.10 - 5.00. New quotes use the new value immediately.</p>',
                'Save', 'uw.factor.save', function(d) { UI.toast('Factor updated (was ' + d.previous + ')'); load(); }, { type: b.readAttribute('data-t'), key: b.readAttribute('data-k') }); }); }); } });
    var load = function() { Api.call('uw.factors', {}, function(rows) { grid.render(rows); }); };
    load();
};

Screens.moratoria = function(panel) {
    panel.update('<h2>Binding Moratoria</h2><div class="toolbar"><button class="btn nw">New moratorium...</button></div><div class="res"></div>');
    var grid = new Grid(panel.down('.res'), [Cols.text('name', 'Name'), Cols.text('state', 'State'), Cols.text('zip_prefix', 'ZIP prefix'), Cols.date('start_date', 'Start'), Cols.date('end_date', 'End'), Cols.tag('status', 'Status'),
        { key: 'mor_id', title: '', fmt: function(v, r) { return r.status === 'ACTIVE' && Session.has('UW_RATES') ? '<button class="btn small lift" data-id="' + v + '">Lift</button>' : ''; } }],
        { empty: 'No moratoria.', afterRender: function(c) { c.select('.lift').each(function(b) { b.observe('click', function() { Modal.confirm('Lift moratorium', 'Allow new business again?', 'Lift', 'uw.moratorium.lift', { id: b.readAttribute('data-id') }, load); }); }); } });
    var load = function() { Api.call('uw.moratoria', {}, function(rows) { grid.render(rows); }); };
    panel.down('.nw').observe('click', function() {
        Modal.form('New moratorium', '<div class="row"><label>Name</label><input type="text" name="name" class="w-l" /></div><div class="row"><label>State / ZIP prefix</label><input type="text" name="state" style="width:30px" maxlength="2" /> <input type="text" name="zipPrefix" class="w-s" maxlength="5" /></div>' +
            '<div class="row"><label>Start / End</label><input type="text" name="startDate" class="w-s" value="' + Fmt.today(0) + '" /> <input type="text" name="endDate" class="w-s" value="' + Fmt.today(30) + '" /></div>', 'Save', 'uw.moratorium.save', function() { UI.toast('Moratorium saved'); load(); });
    });
    load();
};

Screens.reinsurance = function(panel) {
    panel.update('<h2>Reinsurance</h2><div class="toolbar"><button class="btn nt">New treaty...</button></div><h3>Treaties</h3><div class="tr"></div><h3>Recent cessions</h3><div class="cs"></div>');
    var tg = new Grid(panel.down('.tr'), [Cols.text('name', 'Treaty'), Cols.text('treaty_type', 'Type'), { key: 'cession_pct', title: 'Cession %', cls: 'num' }, Cols.money('retention', 'Retention'), Cols.money('limit_amt', 'Limit'),
        Cols.date('eff_date', 'Effective'), Cols.date('exp_date', 'Expires'), Cols.money('ceded_premium', 'Ceded premium'), Cols.money('ceded_loss', 'Ceded loss'), Cols.tag('status', 'Status')], { empty: 'No treaties.' });
    var cg = new Grid(panel.down('.cs'), [Cols.text('period', 'Period'), Cols.text('treaty', 'Treaty'), Cols.text('policy_no', 'Policy'), Cols.text('claim_no', 'Claim'), Cols.money('ceded_premium', 'Ceded premium'), Cols.money('ceded_loss', 'Ceded loss')], { empty: 'No cessions yet - run the REINSURANCE job.' });
    var load = function() { Api.call('reins.view', {}, function(d) { tg.render(d.treaties); cg.render(d.cessions); }); };
    panel.down('.nt').observe('click', function() {
        Modal.form('New treaty', '<div class="row"><label>Name</label><input type="text" name="name" class="w-l" /></div><div class="row"><label>Type</label><select name="type"><option>QUOTA_SHARE</option><option>XOL</option></select></div>' +
            '<div class="row"><label>Cession % (0-1)</label><input type="text" name="cessionPct" class="w-s" value="0.30" /></div><div class="row"><label>XOL retention / limit</label><input type="text" name="retention" class="w-m" /> <input type="text" name="limit" class="w-m" /></div>' +
            '<div class="row"><label>Effective / Expiry</label><input type="text" name="effDate" class="w-s" value="' + Fmt.today(0) + '" /> <input type="text" name="expDate" class="w-s" value="' + Fmt.today(365) + '" /></div>', 'Save', 'reins.treaty.save', function() { UI.toast('Treaty saved'); load(); });
    });
    load();
};
