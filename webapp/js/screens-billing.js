/* screens-billing.js - billing inquiry, payment entry, refunds, payment plans, commissions. */
Screens.openBilling = function(policyNo) {
    Workspace.open('bill', 'Billing ' + (policyNo || ''), function(panel) { Screens.billing(panel, policyNo); }, policyNo || '');
};

Screens.billing = function(panel, policyNo) {
    panel.update('<h2>Billing Inquiry</h2><fieldset><legend>Policy</legend><form class="bf" action="#"><input type="text" name="policyNo" class="w-m" placeholder="Policy # e.g. P500001" value="' + UI.esc(policyNo || '') + '" /> <button type="submit" class="btn primary">Inquire</button></form></fieldset>' +
        '<div class="msg error er" style="display:none"></div><div class="res"></div>');
    var er = panel.down('.er'), res = panel.down('.res'), current = null;
    var load = function() {
        er.hide();
        Api.call('billing.inquiry', { policyNo: panel.down('[name=policyNo]').value }, function(d) { current = d; draw(d); }, { onError: function(e) { res.update(''); er.update(UI.esc(e.message)).show(); } });
    };
    var draw = function(d) {
        var b = d.balance;
        res.update('<table class="kv"><tr><td class="k">Policy</td><td>' + UI.esc(d.policy_no) + ' ' + Fmt.tag(d.status) + ' - ' + UI.esc(d.insured) + '</td><td class="k">Plan</td><td>' + UI.esc(d.pay_plan) + '</td></tr>' +
            '<tr><td class="k">Billed</td><td>' + Fmt.money(b.billed) + '</td><td class="k">Received</td><td>' + Fmt.money(b.received) + '</td></tr>' +
            '<tr><td class="k">Outstanding</td><td><b>' + Fmt.money(b.outstanding) + '</b></td><td class="k">Credit / refunded</td><td>' + Fmt.money(b.credit) + ' / ' + Fmt.money(b.refunded) + '</td></tr></table>' +
            '<div class="toolbar">' + (Session.has('BILL_PAY') ? '<button class="btn primary pay">Record payment...</button><button class="btn plan">Change payment plan...</button>' : '') +
            (Session.has('BILL_REFUND') ? '<button class="btn rf">Request refund...</button>' : '') + '<button class="btn pr no-print" onclick="window.print()">Print</button></div>' +
            '<h3>Invoices</h3><div class="ig"></div><h3>Payments</h3><div class="pg"></div><h3>Refunds</h3><div class="rg"></div><h3>Plan history</h3><div class="plg"></div>');
        new Grid(res.down('.ig'), [Cols.text('inv_no', 'Invoice'), Cols.date('due_date', 'Due'), Cols.money('amount', 'Amount'), Cols.money('paid_amount', 'Paid'), Cols.money('late_fee', 'Late fee'), Cols.tag('status', 'Status')], { empty: 'No invoices.' }).render(d.invoices);
        new Grid(res.down('.pg'), [{ key: 'pmt_id', title: '#', cls: 'num' }, Cols.ts('received_at', 'Received'), Cols.money('amount', 'Amount'), Cols.text('method', 'Method'), Cols.text('reference', 'Reference'), Cols.text('username', 'By')], { empty: 'No payments.' }).render(d.payments);
        new Grid(res.down('.rg'), [{ key: 'refund_id', title: '#', cls: 'num' }, Cols.ts('ts', 'When'), Cols.money('amount', 'Amount'), Cols.text('reason', 'Reason'), Cols.tag('status', 'Status'), Cols.text('requested_by', 'Requested by'), Cols.text('check_no', 'Check')], { empty: 'No refunds.' }).render(d.refunds);
        new Grid(res.down('.plg'), [Cols.ts('created_at', 'When'), Cols.text('plan_type', 'Plan'), { key: 'installments', title: 'Installments', cls: 'num' }, Cols.money('down_payment', 'First installment')], { empty: 'None.' }).render(d.plans);
        var on = function(s, f) { var x = res.down(s); if (x) { x.observe('click', f); } };
        on('.pay', function() {
            LOOKUPS.load('PAY_METHOD', function(ms) {
                Modal.form('Record payment - ' + d.policy_no, '<div class="row"><label>Outstanding</label>' + Fmt.money(b.outstanding) + '</div><div class="row"><label>Amount <span class="req">*</span></label><input type="text" name="amount" class="w-m" value="' + (parseFloat(b.outstanding) > 0 ? UI.esc(b.outstanding) : '') + '" /></div>' +
                    '<div class="row"><label>Method</label><select name="method">' + UI.options(ms, 'code', 'label') + '</select></div><div class="row"><label>Reference / check #</label><input type="text" name="reference" class="w-m" /></div>', 'Post payment', 'billing.pay',
                    function(r) { UI.toast('Payment posted' + (parseFloat(r.unapplied) > 0 ? ', ' + Fmt.money(r.unapplied) + ' held as credit' : '')); load(); }, { policyId: d.policy_id });
            });
        });
        on('.plan', function() { Modal.form('Change payment plan', '<div class="row"><label>New plan</label><select name="plan"><option>ANNUAL</option><option>SEMI</option><option>QUARTERLY</option><option>MONTHLY</option></select></div><p class="small">Re-plans the unpaid open balance. Partial or overdue invoices must be settled first.</p>', 'Apply', 'billing.plan', function(r) { UI.toast(r.invoices + ' invoice(s) created for ' + Fmt.money(r.remaining)); load(); }, { policyId: d.policy_id }); });
        on('.rf', function() { Modal.form('Request refund', '<div class="row"><label>Available credit</label>' + Fmt.money(b.credit) + '</div><div class="row"><label>Amount</label><input type="text" name="amount" class="w-m" /></div><div class="row"><label>Reason</label><input type="text" name="reason" class="w-l" /></div>', 'Request', 'billing.refund.request', function() { UI.toast('Refund requested'); load(); }, { policyId: d.policy_id }); });
    };
    panel.down('form.bf').observe('submit', function(ev) { ev.stop(); load(); });
    if (policyNo) { load(); }
};

Screens.refundQueue = function(panel) {
    panel.update('<h2>Refund Processing</h2><div class="toolbar"><button class="btn rl">Refresh</button></div><div class="res"></div>');
    var grid = new Grid(panel.down('.res'), [{ key: 'refund_id', title: '#', cls: 'num' }, Cols.text('policy_no', 'Policy'), Cols.money('amount', 'Amount'), Cols.text('reason', 'Reason'), Cols.tag('status', 'Status'), Cols.text('requested_by', 'Requested by'), Cols.ts('ts', 'When'),
        { key: 'refund_id', title: '', fmt: function(v, r) {
            if (!Session.has('BILL_APPROVE')) { return ''; }
            if (r.status === 'REQUESTED') { return '<button class="btn small d" data-id="' + v + '" data-d="approve">Approve</button><button class="btn small d danger" data-id="' + v + '" data-d="reject">Reject</button>'; }
            return '<button class="btn small is" data-id="' + v + '">Issue check</button>'; } }],
        { empty: 'No refunds awaiting action.', afterRender: function(c) {
            c.select('.d').each(function(b) { b.observe('click', function() { Api.call('billing.refund.decide', { id: b.readAttribute('data-id'), decision: b.readAttribute('data-d') }, function() { UI.toast('Recorded'); load(); }, { button: b }); }); });
            c.select('.is').each(function(b) { b.observe('click', function() { Api.call('billing.refund.issue', { id: b.readAttribute('data-id') }, function(d) { UI.toast('Issued, check ' + d.check_no); load(); }, { button: b }); }); }); } });
    var load = function() { Api.call('billing.refund.pending', {}, function(rows) { grid.render(rows); }); };
    panel.down('.rl').observe('click', load); load();
};

Screens.commissions = function(panel) {
    panel.update('<h2>Commission Statement</h2><div class="toolbar"><input type="text" class="pd w-s" placeholder="yyyy-mm" /> <button class="btn primary go">Show</button> <button class="btn pay danger">Mark period paid</button> <button class="btn" onclick="window.print()">Print</button></div><div class="tot"></div><div class="res"></div>');
    var grid = new Grid(panel.down('.res'), [Cols.text('agent_code', 'Agent'), Cols.text('name', 'Name'), Cols.text('period', 'Period'), Cols.text('policy_no', 'Policy'), Cols.money('amount', 'Commission'), Cols.tag('status', 'Status')], { empty: 'No commissions for this selection.' });
    var load = function() { Api.call('billing.commissions', { period: panel.down('.pd').value }, function(d) { grid.render(d.rows); panel.down('.tot').update('<p><b>Total: ' + Fmt.money(d.total) + '</b></p>'); }); };
    panel.down('.go').observe('click', load);
    panel.down('.pay').observe('click', function() { var p = panel.down('.pd').value; if (!p) { UI.toast('Enter a period first', 'error'); return; } Modal.confirm('Pay commissions', 'Mark all accrued commissions for ' + p + ' as paid?', 'Mark paid', 'billing.commissions.pay', { period: p }, function(r) { UI.toast(r.paid + ' commission(s) paid'); load(); }); });
    load();
};
