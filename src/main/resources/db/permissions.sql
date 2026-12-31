-- Exactly what the app's login may do. Runs last, with every schema change. A table that is not listed here can only be read,
-- so a new table that the app writes to must be added.
REVOKE ALL ON ALL TABLES IN SCHEMA ref, org, iam, casework, workflow, docs, ai, reporting, integration, audit FROM PUBLIC, acms_app;
GRANT USAGE ON SCHEMA ref, org, iam, casework, workflow, docs, ai, reporting, integration, audit TO acms_app;
GRANT SELECT ON ALL TABLES IN SCHEMA ref, org, iam, casework, workflow, docs, ai, reporting, integration, audit TO acms_app;

-- The three logs: add only. The ID and the time are left out on purpose, so an entry that supplies its own time is refused.
GRANT INSERT (actor_user_id, action, resource_type, resource_id, case_id, request_id, source_ip, before_data, after_data, reason, result) ON audit.events TO acms_app;
GRANT INSERT (user_id, event_type, provider, success, source_ip, client_info, failure_code) ON iam.auth_events TO acms_app;
GRANT INSERT (document_id, document_version_id, user_id, action, purpose, source_ip, request_id) ON docs.document_access_events TO acms_app;

-- Users. An administrator can add one with its rank and unit. After that, ranks and unit grants can only be read. A name or username never changes.
GRANT INSERT (login_name, display_name, email, phone, home_unit_id, is_active, archived_at) ON iam.users TO acms_app;
GRANT UPDATE (password_hash, is_active, last_login_at, email, phone, archived_at) ON iam.users TO acms_app;
GRANT INSERT (user_id, role_id, unit_id, granted_by) ON iam.user_roles TO acms_app;
GRANT INSERT (user_id, unit_id, scope_mode, granted_by) ON iam.user_jurisdictions TO acms_app;
GRANT INSERT, UPDATE ON iam.login_state, iam.user_supervisors, iam.user_settings, iam.user_photos TO acms_app;
GRANT INSERT, UPDATE, DELETE ON iam.login_attempts TO acms_app;

-- Cases and complaints
GRANT INSERT, UPDATE ON casework.cases, casework.case_registrations, casework.case_assignments, casework.complaints, casework.number_counters, casework.registration_drafts,
    casework.trap_details, casework.da_details, casework.misconduct_details, casework.surprise_check_details, casework.discreet_enquiry_details, casework.regular_enquiry_details TO acms_app;
-- Old cases from a file
GRANT INSERT, UPDATE (lines, columns, status, rows_imported, imported_at, undone_at, undone_by, undo_reason) ON integration.case_imports TO acms_app;
GRANT INSERT ON integration.imported_cases TO acms_app;
GRANT INSERT, UPDATE ON casework.court_results, casework.case_municipalities TO acms_app;
GRANT INSERT ON casework.case_handovers, casework.case_links, casework.receipts, casework.case_complaints, casework.case_receipts TO acms_app;
GRANT INSERT, DELETE ON casework.case_parties, casework.case_legal_sections TO acms_app;
GRANT INSERT, UPDATE ON workflow.case_stages TO acms_app;
GRANT INSERT ON workflow.events, workflow.progress_notes, workflow.deadline_extensions TO acms_app;
GRANT INSERT, UPDATE ON workflow.tasks, workflow.escalations TO acms_app;
GRANT INSERT ON workflow.closure_requests TO acms_app;
GRANT UPDATE (status, decided_by, decided_at, comments, reopened_by, reopened_at, reopen_reason) ON workflow.closure_requests TO acms_app;
GRANT UPDATE (days, remind_days) ON workflow.time_limits TO acms_app;
GRANT UPDATE (value) ON workflow.pattern_limits TO acms_app;
GRANT INSERT, UPDATE (read_at) ON iam.notifications TO acms_app;
-- Templates are put away, never deleted. The file of a version never changes.
GRANT INSERT, UPDATE (deleted_at) ON docs.templates TO acms_app;
GRANT INSERT, UPDATE (places) ON docs.template_versions TO acms_app;
GRANT INSERT ON docs.draft_files TO acms_app;
-- Reports are put away, never deleted.
GRANT INSERT, UPDATE (name, spec, every, next_run_at, updated_at, deleted_at) ON reporting.saved_reports TO acms_app;
GRANT INSERT ON reporting.saved_report_runs TO acms_app;
-- Only for the demo commands: see DemoCases.java and OldCases.java.
GRANT SELECT, INSERT ON casework.demo_cleanup TO acms_app;
GRANT UPDATE (undone_at) ON casework.demo_cleanup TO acms_app;
GRANT UPDATE (source_key) ON iam.notifications TO acms_app;
GRANT UPDATE (set_aside_at) ON workflow.progress_notes, workflow.closure_requests, docs.evidence_items TO acms_app;

-- Evidence. Nothing here can be deleted, and a stored file's name, size and fingerprint cannot be changed.
GRANT INSERT ON docs.documents, docs.document_versions, docs.text_chunks, docs.evidence_items, docs.evidence_transfers TO acms_app;
GRANT INSERT (evidence_id, from_custodian_id, to_custodian_id, event_type, recorded_by, notes, receipt_document_id) ON docs.evidence_custody_events TO acms_app;
GRANT UPDATE (current_version_id, status) ON docs.documents TO acms_app;
GRANT UPDATE (custody_status, current_custodian_id, storage_location, withdrawn_at, withdrawn_by, withdrawal_reason) ON docs.evidence_items TO acms_app;
GRANT UPDATE (status, ended_at) ON docs.evidence_transfers TO acms_app;
GRANT INSERT, UPDATE (returned_on, return_note, report_document_id, return_recorded_by, return_recorded_at) ON docs.outside_transfers TO acms_app;

-- Documents written in the app. Versions and AI sentences are never changed. An approved document is also locked by a trigger.
GRANT INSERT ON docs.drafts, docs.draft_documents, docs.draft_evidence, docs.draft_sentences, docs.draft_versions, docs.draft_comments TO acms_app;
GRANT UPDATE (title, content, revision, case_seen, updated_at, status, sent_by, sent_at, reviewer_id, decided_by, decided_at, decision_comments, document_no, document_id, set_aside_at,
              signatory_id, signatory_officer_id, signatory_confirmed_at, signatory_line, file_no, template_version_id) ON docs.drafts TO acms_app;
GRANT UPDATE (resolved_at, resolved_by) ON docs.draft_comments TO acms_app;

-- Search index, lists, agents and reports
GRANT INSERT, UPDATE, DELETE ON docs.search_passages, docs.search_index_state TO acms_app;
GRANT INSERT, UPDATE ON ref.lookup_values TO acms_app;
GRANT INSERT ON ai.interactions, reporting.report_runs, ai.case_agents, ai.agent_users, ai.agent_runs, ai.agent_run_cases TO acms_app;
GRANT UPDATE (name, job, timing, description, is_active, updated_at, deleted_at) ON ai.case_agents TO acms_app;
GRANT UPDATE (is_on, next_run_at) ON ai.agent_users TO acms_app;
GRANT UPDATE (status, finished_at, average_days, note) ON ai.agent_runs TO acms_app;
-- Chats of the AI search. Their owner deletes them, or they are deleted after some time.
GRANT INSERT, DELETE ON ai.chats, ai.chat_turns TO acms_app;
GRANT INSERT, UPDATE (named, version) ON ai.chat_turn_cases TO acms_app;
GRANT UPDATE (title, case_id, last_used_at) ON ai.chats TO acms_app;
GRANT UPDATE (outcome, events) ON ai.chat_turns TO acms_app;
GRANT INSERT ON ai.case_rules, ai.rule_decisions, ai.rule_runs TO acms_app;
GRANT UPDATE (name, description, rule, version, status, is_on, active_from, paused_at, updated_at, deleted_at, looked_at) ON ai.case_rules TO acms_app;
GRANT UPDATE (status, results) ON ai.rule_runs TO acms_app;
