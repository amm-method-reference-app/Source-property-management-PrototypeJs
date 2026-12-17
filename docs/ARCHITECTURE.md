# Architecture and .NET reference mapping

```
Browser (Prototype 1.7.1, XHTML)
   | POST /api/<action>  (header X-Session)      GET /download/..?t=   POST /upload
   v
Jetty 7 -> ApiServlet / DownloadServlet / UploadServlet -> Routes (85 actions)
   v
Services: Customer Policy Rating Claim Fraud Billing Underwriting Workflow Job Report Admin
   |  (permission check, validation, status rules, transaction, audit)
   v
Db (JDBC, parameterized, thread-bound transactions) -> HSQLDB 2.2.8 file database
```
Authorization is checked in every service method (`Ctx.require`), never in the browser. Money is `DECIMAL(14,2)`; one transaction wraps related updates and audit rows.

## Requirements you listed - status
| Requirement | Status |
| --- | --- |
| Reference .NET screens and workflows | Mapped below; reference inspected, not run |
| Separate Prototype.js application | Done: this folder |
| Preserve legacy AJAX-era UI | Done: tabbed workspace, menu bar, status bar, modal dialogs |
| No React/Angular/modern frameworks | Done: only Prototype 1.7.1 |
| Database, source, tests | Done (HSQLDB, 85 actions, 56 tests) |
| Project summary, token usage, runtime screenshots | Done; token page mostly "unavailable" (data not exposed); 6 screenshots |
| Folder name `Source-property-management-UI-M041` | Done |
Note: you named the domain "Property Management" earlier but the reference is property insurance; you confirmed insurance.

## .NET form -> new screen
| .NET form(s) | Prototype screen | Browser-tested |
| --- | --- | --- |
| frmLogin, frmMain, frmDashboardMain | login, menu, Dashboard | yes |
| frmCustomerSearch/Entry, frmPropertyEntry | Customer Search, New Customer, Add property | no |
| frmPolicySearch/View/Entry, frmQuoteWorksheet, frmCoverageEditor | Policy Search, Policy view, New Quote | yes (search, quote, bind) |
| frmEndorsement, frmPolicyCancellation, frmPolicyReinstatement, frmRenewal | Policy view actions | no |
| frmClaimFNOL/Search/View/Reserve/Payment/StatusChange/Assignment/Activity, frmFraudReview, frmSubrogation | Claim screens | yes (FNOL, reserve, status, payment); others no |
| frmReferralQueue, frmUnderwritingReferral, frmRateTableMaintenance, frmMoratorium, frmReinsuranceView | Referral Queue, Rate Tables, Moratoria, Reinsurance | no |
| frmBillingInquiry, frmPaymentEntry, frmRefundProcessing, frmPaymentPlanSetup, frmCommissionStatement | Billing Inquiry, Refunds, Commissions | no |
| frmDocumentUpload/Viewer, frmCorrespondence, frmTemplateManager | Documents, Letter..., Templates | no |
| frmTaskQueue, frmDiaryManager, frmNotificationCenter | Tasks, Diary, Notifications | no |
| frmReportViewer | Reports (+CSV, print) | yes (run) |
| frmUserManagement, frmRolePermissions, frmPasswordReset, frmSystemConfig, frmLookupMaintenance, frmAuditViewer, frmErrorLogViewer, frmBatchJobMonitor | Admin menu | no |
| frmCatastropheManager, frmLitigationTracker, frmSalvageRecovery, frmVendorManagement | omitted (rationale: out of agreed scope; CAT code field only) | n/a |
