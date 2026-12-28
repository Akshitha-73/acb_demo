-- ACMS realistic synthetic seed data: 100 linked rows for operational tables.
-- Run after acb_postgresql_schema.sql, in one PostgreSQL session.
-- Organization/person/case values are fictional and for local POC use only.
-- Small reference catalogs intentionally retain their real cardinality (6 case types,
-- 10 lifecycle stages, 10 rank-based roles); inventing 100 types/stages/roles would
-- make the reference data misleading. Other operational tables receive 100 records.
CREATE OR REPLACE FUNCTION pg_temp.acms_id(ns text,n integer) RETURNS uuid
LANGUAGE sql IMMUTABLE AS $$ SELECT md5('acms-realistic:'||ns||':'||n::text)::uuid $$;

-- 100 useful lookup values across ten common lookup groups.
INSERT INTO ref.lookup_values(lookup_id,lookup_type,code,label,sort_order)
SELECT pg_temp.acms_id('lookup',i),g.lookup_type,'OPT_'||lpad(((i-1)%10+1)::text,2,'0'),g.labels[((i-1)/10)+1][((i-1)%10)+1],((i-1)%10)+1
FROM generate_series(1,100)i
JOIN LATERAL(SELECT (ARRAY['complaint_status','case_status','priority','complaint_source','document_type','evidence_type','task_status','approval_status','case_outcome','confidentiality'])[((i-1)/10)+1] lookup_type,
(ARRAY[ARRAY['Received','Under scrutiny','Referred for enquiry','Converted to case','Awaiting information','Assigned','Duplicate review','Closed without action','Withdrawn','Archived'],
ARRAY['Registered','Preliminary enquiry','Investigation','Awaiting approval','Chargesheet preparation','Court filing','Judgement awaited','Disposed','Closed','Reopened'],
ARRAY['Routine','Normal','Important','High','Urgent','Time-bound','Supervisory review','Sensitive','Priority review','Immediate action'],
ARRAY['Written petition','Helpline','Email','Online portal','Public grievance','Department referral','Audit referral','Court direction','Media reference','Other recorded source'],
ARRAY['Complaint copy','Office note','Enquiry report','Witness statement','Inspection memorandum','Official correspondence','Chargesheet draft','Court filing','Government action note','Press release draft'],
ARRAY['Documentary record','Electronic record','Physical record','Witness statement','Audio recording','Video recording','Photograph','Financial record','Seized item','Other item'],
ARRAY['Open','In progress','Awaiting information','Submitted for review','Returned for correction','Completed','Cancelled','On hold','Reassigned','Overdue'],
ARRAY['Pending','Approved','Returned for correction','Rejected','Escalated','Withdrawn','Superseded','Awaiting documents','Deferred','Completed'],
ARRAY['Under verification','Enquiry continued','Case registered','Chargesheet filed','Court proceeding','Conviction','Acquittal','Closed no action','Transferred','Pending judgement'],
ARRAY['Public','Internal','Confidential','Restricted','Highly restricted','Need to know','Legal hold','Sealed','Sensitive personal data','Operationally sensitive']]) labels)g ON true
ON CONFLICT DO NOTHING;

-- 100 bureau units in a hierarchy. Use actual district/range names during configuration.
INSERT INTO org.units(unit_id,parent_unit_id,unit_code,unit_name,unit_type)
SELECT pg_temp.acms_id('unit',i),CASE WHEN i=1 THEN NULL ELSE pg_temp.acms_id('unit',greatest(1,i-10)) END,
 'AP-ACB-'||lpad(i::text,3,'0'),
 (ARRAY['Head Office','Visakhapatnam Range','Vijayawada Range','Guntur Range','Tirupati Range','Kurnool Range','Rajamahendravaram Range','Kadapa Unit','Anantapur Unit','Nellore Unit'])[((i-1)%10)+1]||' '||lpad(i::text,3,'0'),
 CASE WHEN i=1 THEN 'head_office' WHEN i<=10 THEN 'range' WHEN i<=60 THEN 'district' ELSE 'unit' END
FROM generate_series(1,100)i ON CONFLICT DO NOTHING;
INSERT INTO org.departments(department_id,parent_department_id,department_code,name)
SELECT pg_temp.acms_id('department',i),CASE WHEN i=1 THEN NULL ELSE pg_temp.acms_id('department',greatest(1,i-10)) END,
 'GOV-'||lpad(i::text,3,'0'),
 (ARRAY['Revenue Department','Municipal Administration','Panchayat Raj','Transport Department','Public Works Department','Education Department','Health Department','Irrigation Department','Energy Department','Rural Development'])[((i-1)%10)+1]||' Division '||lpad(i::text,3,'0')
FROM generate_series(1,100)i ON CONFLICT DO NOTHING;
INSERT INTO org.locations(location_id,district_unit_id,municipality,locality,latitude,longitude,sensitivity)
SELECT pg_temp.acms_id('location',i),pg_temp.acms_id('unit',((i-1)%100)+1),
 (ARRAY['Visakhapatnam','Vijayawada','Guntur','Tirupati','Kurnool','Rajamahendravaram','Nellore','Anantapur','Kadapa','Ongole','Eluru','Srikakulam','Machilipatnam'])[((i-1)%13)+1],
 'Ward '||lpad((((i-1)%50)+1)::text,2,'0'),16.50+((i%40)*0.01),80.60+((i%40)*0.01),'restricted'
FROM generate_series(1,100)i ON CONFLICT DO NOTHING;

-- Rank-oriented RBAC. Function-specific permissions remain separately configurable.
INSERT INTO iam.roles(role_id,code,name,description)
SELECT pg_temp.acms_id('role',i),
 (ARRAY['DG','ADG','IG','DIG','SP','ADDITIONAL_SP','DSP','INSPECTOR','SUB_INSPECTOR','ADMINISTRATOR'])[i],
 (ARRAY['Director General','Additional Director General','Inspector General','Deputy Inspector General','Superintendent of Police','Additional Superintendent of Police','Deputy Superintendent of Police','Inspector','Sub-Inspector','System Administrator'])[i],
 'ACB rank or platform role' FROM generate_series(1,10)i ON CONFLICT DO NOTHING;
INSERT INTO iam.permissions(permission_id,code,resource,action,description)
SELECT pg_temp.acms_id('permission',i),'ACMS_'||upper(r.resource)||'_'||upper(a.action),r.resource,a.action,'Permission for '||a.action||' on '||r.resource
FROM generate_series(1,100)i
CROSS JOIN LATERAL (SELECT (ARRAY['case','complaint','receipt','document','evidence','workflow','task','report','user','configuration','agent','analytics','department','location','audit','migration','approval','notification','investigation','court_record'])[((i-1)/5)+1] resource)r
CROSS JOIN LATERAL (SELECT (ARRAY['read','create','update','approve','export'])[((i-1)%5)+1] action)a
ON CONFLICT DO NOTHING;
INSERT INTO iam.role_permissions(role_id,permission_id)
SELECT pg_temp.acms_id('role',((i-1)%10)+1),pg_temp.acms_id('permission',i)
FROM generate_series(1,100)i ON CONFLICT DO NOTHING;

WITH first_names AS (SELECT ARRAY['Anil','Kiran','Ravi','Suresh','Prasad','Vijay','Arun','Mohan','Rajesh','Naresh','Lakshmi','Padma','Sujatha','Divya','Kavitha','Sandhya','Meena','Anusha','Swathi','Harika'] a),
last_names AS (SELECT ARRAY['Reddy','Rao','Kumar','Naidu','Varma'] a)
INSERT INTO iam.users(user_id,login_name,employee_no,display_name,email,phone,home_unit_id,preferred_locale,is_active)
SELECT pg_temp.acms_id('user',i),'acb.'||lower(f.a[((i-1)%20)+1])||'.'||lpad(i::text,3,'0'),'APACB-'||lpad(i::text,5,'0'),f.a[((i-1)%20)+1]||' '||l.a[((i-1)/20)+1],
 'officer'||i||'@acb.example.invalid','+91-90000-'||lpad(i::text,5,'0'),pg_temp.acms_id('unit',i),'en',true
FROM generate_series(1,100)i CROSS JOIN first_names f CROSS JOIN last_names l ON CONFLICT DO NOTHING;
INSERT INTO iam.user_roles(user_role_id,user_id,role_id,unit_id,granted_by)
SELECT pg_temp.acms_id('userrole',i),pg_temp.acms_id('user',i),pg_temp.acms_id('role',((i-1)%10)+1),pg_temp.acms_id('unit',i),pg_temp.acms_id('user',1)
FROM generate_series(1,100)i ON CONFLICT DO NOTHING;
INSERT INTO iam.user_jurisdictions(grant_id,user_id,unit_id,scope_mode,granted_by)
SELECT pg_temp.acms_id('jurisdiction',i),pg_temp.acms_id('user',i),pg_temp.acms_id('unit',i),CASE WHEN i%4=0 THEN 'descendants' ELSE 'unit_only' END,pg_temp.acms_id('user',1)
FROM generate_series(1,100)i ON CONFLICT DO NOTHING;
INSERT INTO iam.auth_events(auth_event_id,user_id,event_type,provider,success,source_ip)
SELECT pg_temp.acms_id('auth',i),pg_temp.acms_id('user',i),CASE WHEN i%17=0 THEN 'otp_verified' ELSE 'login' END,'local_poc',true,('192.0.2.'||((i-1)%250+1))::inet FROM generate_series(1,100)i ON CONFLICT DO NOTHING;

INSERT INTO casework.complaints(complaint_id,complaint_no,source_type,source_reference,summary,allegation,department_id,location_id,status,submitted_by)
SELECT pg_temp.acms_id('complaint',i),'ACB/COMP/2026/'||lpad(i::text,5,'0'),(ARRAY['written','helpline','email','public_grievance','referral'])[((i-1)%5)+1],
 'INWARD/2026/'||lpad(i::text,5,'0'),'Allegation concerning a public procurement or service decision, reference '||i,
 'Reported irregularity requiring preliminary verification; fictional scenario.',pg_temp.acms_id('department',i),pg_temp.acms_id('location',i),
 (ARRAY['received','under_scrutiny','referred_for_enquiry','closed_no_action'])[((i-1)%4)+1],pg_temp.acms_id('user',i)
FROM generate_series(1,100)i ON CONFLICT DO NOTHING;
INSERT INTO casework.receipts(receipt_id,receipt_no,complaint_id,receiving_unit_id,received_by,channel,status,notes)
SELECT pg_temp.acms_id('receipt',i),'ACB/INW/2026/'||lpad(i::text,5,'0'),pg_temp.acms_id('complaint',i),pg_temp.acms_id('unit',i),pg_temp.acms_id('user',i),
 (ARRAY['physical','email','portal','helpline'])[((i-1)%4)+1],'registered','Diary entry linked to complaint record.' FROM generate_series(1,100)i ON CONFLICT DO NOTHING;
INSERT INTO casework.cases(case_id,case_no,case_type_id,primary_unit_id,department_id,registered_at,current_stage_id,status,priority,title,summary,case_attributes,created_by,updated_by)
SELECT pg_temp.acms_id('case',i),'ACB/'||to_char(date '2026-01-01'+(i%300),'YYYY')||'/'||lpad(i::text,5,'0'),ct.case_type_id,
pg_temp.acms_id('unit',i),pg_temp.acms_id('department',i),now()-make_interval(days=>i),st.stage_id,
(ARRAY['registered','investigation','awaiting_approval','chargesheet_preparation','disposed'])[((i-1)%5)+1],(ARRAY['normal','high','urgent'])[((i-1)%3)+1],
(ARRAY['Procurement process verification','Public works contract enquiry','Assets and income verification','Demand for undue advantage enquiry','Municipal service irregularity review','Departmental conduct enquiry'])[((i-1)%6)+1]||' - '||lpad(i::text,4,'0'),
'Fictional POC case. Allegation and names are synthetic; verify all facts before any operational use.',
jsonb_build_object('reference_no','ACB-REF-'||lpad(i::text,5,'0'),'financial_year',2026,'synthetic',true),pg_temp.acms_id('user',i),pg_temp.acms_id('user',i)
FROM generate_series(1,100)i
JOIN LATERAL (SELECT case_type_id FROM ref.case_types WHERE code=(ARRAY['TRAP','DA','CRIMINAL_MISCONDUCT','SURPRISE_CHECK','DISCREET_ENQUIRY','REGULAR_ENQUIRY'])[((i-1)%6)+1])ct ON true
JOIN LATERAL (SELECT stage_id FROM ref.lifecycle_stages ORDER BY sequence_no OFFSET ((i-1)%10) LIMIT 1)st ON true
ON CONFLICT DO NOTHING;
INSERT INTO casework.case_complaints(case_id,complaint_id,link_type,linked_by)
SELECT pg_temp.acms_id('case',i),pg_temp.acms_id('complaint',i),'originating',pg_temp.acms_id('user',i) FROM generate_series(1,100)i ON CONFLICT DO NOTHING;
INSERT INTO casework.case_receipts(case_id,receipt_id,link_type,linked_by)
SELECT pg_temp.acms_id('case',i),pg_temp.acms_id('receipt',i),'initial',pg_temp.acms_id('user',i) FROM generate_series(1,100)i ON CONFLICT DO NOTHING;
INSERT INTO casework.case_parties(party_id,case_id,party_type,role_in_case,person_name,organization_name,department_id,employee_reference,created_by)
SELECT pg_temp.acms_id('party',i),pg_temp.acms_id('case',i),(ARRAY['public_servant','complainant','witness','contractor'])[((i-1)%4)+1],(ARRAY['subject','complainant','witness','related_party'])[((i-1)%4)+1],
'Individual '||lpad(i::text,3,'0'),NULL,pg_temp.acms_id('department',i),'EMP-REF-'||lpad(i::text,5,'0'),pg_temp.acms_id('user',i) FROM generate_series(1,100)i ON CONFLICT DO NOTHING;
INSERT INTO casework.case_assignments(assignment_id,case_id,user_id,assignment_role,assigned_unit_id,assigned_by,reason,status)
SELECT pg_temp.acms_id('assignment',i),pg_temp.acms_id('case',i),pg_temp.acms_id('user',((i+6-1)%100)+1),(ARRAY['investigating_officer','supervising_officer'])[((i-1)%2)+1],pg_temp.acms_id('unit',i),pg_temp.acms_id('user',1),'Assignment recorded by supervisory officer','active' FROM generate_series(1,100)i ON CONFLICT DO NOTHING;

-- Ten configurable workflows, each with ten lifecycle steps (100 step rows).
INSERT INTO workflow.definitions(workflow_id,code,name,applies_to_case_type_id,version,created_by)
SELECT pg_temp.acms_id('workflow',i),'ACB-WF-'||lpad(i::text,3,'0'),'Case lifecycle workflow '||i,
(SELECT case_type_id FROM ref.case_types ORDER BY code OFFSET ((i-1)%6) LIMIT 1),1,pg_temp.acms_id('user',1) FROM generate_series(1,10)i ON CONFLICT DO NOTHING;
INSERT INTO workflow.definition_steps(step_id,workflow_id,stage_id,sequence_no,default_sla,requires_approval,config)
SELECT pg_temp.acms_id('step',((w-1)*10)+s),pg_temp.acms_id('workflow',w),st.stage_id,s,make_interval(days=>CASE WHEN s<7 THEN 14 ELSE 30 END),s IN (4,6,8,9),jsonb_build_object('sequence',s)
FROM generate_series(1,10)w CROSS JOIN generate_series(1,10)s
JOIN LATERAL(SELECT stage_id FROM ref.lifecycle_stages ORDER BY sequence_no OFFSET(s-1) LIMIT 1)st ON true ON CONFLICT DO NOTHING;
-- One stage instance per case, with the corresponding case-specific workflow step.
INSERT INTO workflow.case_stages(case_stage_id,case_id,step_id,stage_id,status,started_at,completed_at,due_at,owner_user_id,owner_unit_id,outcome,notes)
SELECT pg_temp.acms_id('case_stage',i),pg_temp.acms_id('case',i),pg_temp.acms_id('step',i),st.stage_id,
CASE WHEN i%4=0 THEN 'completed' ELSE 'in_progress' END,now()-make_interval(days=>i%90),CASE WHEN i%4=0 THEN now()-interval '1 day' END,now()+make_interval(days=>7+(i%21)),pg_temp.acms_id('user',i),pg_temp.acms_id('unit',i),CASE WHEN i%4=0 THEN 'reviewed' END,'Stage activity recorded for fictional POC case'
FROM generate_series(1,100)i JOIN LATERAL(SELECT stage_id FROM ref.lifecycle_stages ORDER BY sequence_no OFFSET((i-1)%10) LIMIT 1)st ON true ON CONFLICT DO NOTHING;
INSERT INTO workflow.tasks(task_id,case_id,case_stage_id,title,description,status,priority,assigned_user_id,created_by,due_at)
SELECT pg_temp.acms_id('task',i),pg_temp.acms_id('case',i),pg_temp.acms_id('case_stage',i),'Review enquiry material '||i,'Review records and update the case stage.',(ARRAY['open','in_progress','completed','awaiting_review'])[((i-1)%4)+1],(ARRAY['normal','high','urgent'])[((i-1)%3)+1],pg_temp.acms_id('user',i),pg_temp.acms_id('user',1),now()+make_interval(days=>7+(i%20)) FROM generate_series(1,100)i ON CONFLICT DO NOTHING;
INSERT INTO workflow.approvals(approval_id,case_id,case_stage_id,requested_by,approver_id,status,requested_at,decided_at,decision_notes)
SELECT pg_temp.acms_id('approval',i),pg_temp.acms_id('case',i),pg_temp.acms_id('case_stage',i),pg_temp.acms_id('user',i),pg_temp.acms_id('user',((i%10)+1)),(ARRAY['pending','approved','returned'])[((i-1)%3)+1],now()-interval '1 day',CASE WHEN i%3=1 THEN NULL ELSE now() END,CASE WHEN i%3=1 THEN NULL ELSE 'Review recorded in POC' END FROM generate_series(1,100)i ON CONFLICT DO NOTHING;
INSERT INTO workflow.escalations(escalation_id,case_id,task_id,reason_code,escalated_from,escalated_to,status,resolution)
SELECT pg_temp.acms_id('escalation',i),pg_temp.acms_id('case',i),pg_temp.acms_id('task',i),(ARRAY['overdue_task','pending_approval','resource_reassignment'])[((i-1)%3)+1],pg_temp.acms_id('user',i),pg_temp.acms_id('user',((i%10)+1)),(ARRAY['open','resolved'])[((i-1)%2)+1],CASE WHEN i%2=0 THEN 'Reassigned for follow-up' END FROM generate_series(1,100)i ON CONFLICT DO NOTHING;
INSERT INTO workflow.events(event_id,case_id,case_stage_id,event_type,from_status,to_status,actor_id,reason,details)
SELECT pg_temp.acms_id('wf_event',i),pg_temp.acms_id('case',i),pg_temp.acms_id('case_stage',i),'status_changed','pending','in_progress',pg_temp.acms_id('user',i),'Stage work commenced',jsonb_build_object('sequence',i) FROM generate_series(1,100)i ON CONFLICT DO NOTHING;

INSERT INTO docs.documents(document_id,case_id,document_type,title,classification,linked_stage_id,uploaded_by,status)
SELECT pg_temp.acms_id('document',i),pg_temp.acms_id('case',i),(ARRAY['complaint_copy','office_note','enquiry_report','statement','inspection_memo','correspondence'])[((i-1)%6)+1],
(ARRAY['Complaint record','Office note','Enquiry report','Witness statement','Inspection memorandum','Official correspondence'])[((i-1)%6)+1]||' '||lpad(i::text,4,'0'),'restricted',pg_temp.acms_id('case_stage',i),pg_temp.acms_id('user',i),'active' FROM generate_series(1,100)i ON CONFLICT DO NOTHING;
INSERT INTO docs.document_versions(document_version_id,document_id,version_no,storage_key,original_filename,mime_type,size_bytes,sha256,uploaded_by,ocr_status,metadata)
SELECT pg_temp.acms_id('document_version',i),pg_temp.acms_id('document',i),1,'cases/'||pg_temp.acms_id('case',i)::text||'/documents/'||pg_temp.acms_id('document',i)::text||'.txt','case-record-'||lpad(i::text,4,'0')||'.txt','text/plain',2048+i,md5('fictional-acb-document-'||i),pg_temp.acms_id('user',i),'complete',jsonb_build_object('language','en','synthetic',true) FROM generate_series(1,100)i ON CONFLICT DO NOTHING;
UPDATE docs.documents d SET current_version_id=pg_temp.acms_id('document_version',i) FROM generate_series(1,100)i WHERE d.document_id=pg_temp.acms_id('document',i) AND d.current_version_id IS NULL;
INSERT INTO docs.evidence_items(evidence_id,case_id,document_id,evidence_no,evidence_type,description,collected_at,collected_by,custody_status,current_custodian_id,seal_reference,storage_location,sensitivity)
SELECT pg_temp.acms_id('evidence',i),pg_temp.acms_id('case',i),pg_temp.acms_id('document',i),'ACB-EV-'||lpad(i::text,5,'0'),(ARRAY['documentary','electronic_record','physical_record','statement'])[((i-1)%4)+1],'Item received and catalogued for enquiry '||i,now()-make_interval(days=>i%30),pg_temp.acms_id('user',i),(ARRAY['held','transferred','submitted_for_examination'])[((i-1)%3)+1],pg_temp.acms_id('user',i),'SEAL-'||lpad(i::text,5,'0'),'Evidence room rack '||((i-1)%20+1),'restricted' FROM generate_series(1,100)i ON CONFLICT DO NOTHING;
INSERT INTO docs.evidence_custody_events(custody_event_id,evidence_id,from_custodian_id,to_custodian_id,event_type,recorded_by,notes,receipt_document_id)
SELECT pg_temp.acms_id('custody',i),pg_temp.acms_id('evidence',i),NULL,pg_temp.acms_id('user',i),'received',pg_temp.acms_id('user',i),'Receipt and custody recorded',pg_temp.acms_id('document',i) FROM generate_series(1,100)i ON CONFLICT DO NOTHING;
INSERT INTO docs.text_chunks(chunk_id,document_version_id,chunk_no,page_from,page_to,text_content,text_hash,embedding_provider,embedding_model,vector_collection,vector_id,indexed_at)
SELECT pg_temp.acms_id('chunk',i),pg_temp.acms_id('document_version',i),1,1,2,'Fictional extracted text concerning procurement, public service records, and enquiry reference '||i,md5('text-chunk-'||i),'local','bge-small-en-v1.5','acms_case_documents',pg_temp.acms_id('vector',i)::text,now() FROM generate_series(1,100)i ON CONFLICT DO NOTHING;
INSERT INTO docs.document_access_events(access_event_id,document_id,document_version_id,user_id,action,purpose,source_ip,request_id)
SELECT pg_temp.acms_id('doc_access',i),pg_temp.acms_id('document',i),pg_temp.acms_id('document_version',i),pg_temp.acms_id('user',i),(ARRAY['view','download','print','export'])[((i-1)%4)+1],'Casework review',('198.51.100.'||((i-1)%250+1))::inet,pg_temp.acms_id('request',i) FROM generate_series(1,100)i ON CONFLICT DO NOTHING;

INSERT INTO ai.agents(agent_id,code,name,description,instructions,input_schema,output_schema,model_profile,created_by)
SELECT pg_temp.acms_id('agent',i),'ACB_AGENT_'||lpad(i::text,3,'0'),(ARRAY['Case Summary Assistant','Document Review Assistant','Enquiry Checklist Assistant','Pending Case Monitor','MIS Query Assistant','Translation Draft Assistant','Evidence Index Assistant','Workflow Review Assistant','Report Draft Assistant','Search Assistant'])[((i-1)%10)+1]||' '||lpad(i::text,3,'0'),'Restricted POC assistant for authorized casework','Use only authorized records. Cite source records and label generated text as a draft.','{}','{}','local-inference',pg_temp.acms_id('user',1) FROM generate_series(1,100)i ON CONFLICT DO NOTHING;
INSERT INTO ai.agent_tools(agent_id,tool_code,tool_config)
SELECT pg_temp.acms_id('agent',i),(ARRAY['case_summary','document_search','case_statistics','draft_report','task_status'])[((i-1)%5)+1],jsonb_build_object('read_only',true) FROM generate_series(1,100)i ON CONFLICT DO NOTHING;
INSERT INTO ai.agent_permissions(agent_id,role_id,unit_id,allowed_actions)
SELECT pg_temp.acms_id('agent',i),pg_temp.acms_id('role',((i-1)%10)+1),pg_temp.acms_id('unit',i),ARRAY['read_authorized_records'] FROM generate_series(1,100)i ON CONFLICT DO NOTHING;
INSERT INTO ai.interactions(interaction_id,agent_id,user_id,case_id,request_type,prompt_redacted,response_redacted,model_name,status,finished_at,latency_ms,input_tokens,output_tokens)
SELECT pg_temp.acms_id('interaction',i),pg_temp.acms_id('agent',i),pg_temp.acms_id('user',i),pg_temp.acms_id('case',i),(ARRAY['summarize_case','search_documents','draft_summary','case_statistics'])[((i-1)%4)+1],
'Provide a source-grounded summary for authorized case reference '||i,'Draft response generated from fictional POC records; officer review required.','local-inference','completed',now(),750+i,400,120 FROM generate_series(1,100)i ON CONFLICT DO NOTHING;
INSERT INTO ai.interaction_sources(interaction_id,chunk_id,rank,score,quoted_excerpt)
SELECT pg_temp.acms_id('interaction',i),pg_temp.acms_id('chunk',i),1,0.82,'Fictional source excerpt for enquiry reference '||i FROM generate_series(1,100)i ON CONFLICT DO NOTHING;
INSERT INTO ai.workflow_rules(rule_id,name,trigger_type,condition,actions,agent_id,is_active,created_by)
SELECT pg_temp.acms_id('rule',i),(ARRAY['Approaching due date','Approval pending','Stage overdue','New document indexed','Case reassignment review'])[((i-1)%5)+1]||' '||lpad(i::text,3,'0'),(ARRAY['task_due_soon','approval_pending','stage_overdue','document_indexed','assignment_changed'])[((i-1)%5)+1],jsonb_build_object('threshold_days',7),jsonb_build_array(jsonb_build_object('type','notify_supervisor')),pg_temp.acms_id('agent',i),true,pg_temp.acms_id('user',1) FROM generate_series(1,100)i ON CONFLICT DO NOTHING;
INSERT INTO ai.workflow_runs(run_id,rule_id,case_id,started_at,completed_at,status,result)
SELECT pg_temp.acms_id('run',i),pg_temp.acms_id('rule',i),pg_temp.acms_id('case',i),now()-interval '1 hour',now(),(ARRAY['completed','completed','skipped','failed'])[((i-1)%4)+1],jsonb_build_object('action','notification_checked') FROM generate_series(1,100)i ON CONFLICT DO NOTHING;

INSERT INTO reporting.report_definitions(report_id,code,name,description,definition,visibility_role_id,created_by)
SELECT pg_temp.acms_id('report',i),'ACB-RPT-'||lpad(i::text,3,'0'),(ARRAY['Case pendency by unit','Average time by lifecycle stage','Case registrations by category','Officer workload summary','Disposal and outcome summary','Escalation activity','Department-wise complaint summary','Document access report','Monthly case movement','Quarterly leadership summary'])[((i-1)%10)+1]||' '||lpad(i::text,3,'0'),'Role-scoped MIS report definition',jsonb_build_object('period','monthly','scope','authorized_units'),pg_temp.acms_id('role',((i-1)%10)+1),pg_temp.acms_id('user',1) FROM generate_series(1,100)i ON CONFLICT DO NOTHING;
INSERT INTO reporting.report_schedules(schedule_id,report_id,created_by,cron_expression,parameters,format,next_run_at,is_active)
SELECT pg_temp.acms_id('schedule',i),pg_temp.acms_id('report',i),pg_temp.acms_id('user',i),'0 8 1 * *',jsonb_build_object('period','previous_month'),'csv',now()+interval '1 day',true FROM generate_series(1,100)i ON CONFLICT DO NOTHING;
INSERT INTO reporting.report_runs(report_run_id,report_id,requested_by,started_at,finished_at,status,parameters,storage_key,row_count)
SELECT pg_temp.acms_id('report_run',i),pg_temp.acms_id('report',i),pg_temp.acms_id('user',i),now()-interval '1 hour',now(),'completed',jsonb_build_object('period','monthly'),'reports/'||pg_temp.acms_id('report',i)::text||'.csv',i*3 FROM generate_series(1,100)i ON CONFLICT DO NOTHING;
INSERT INTO iam.notifications(notification_id,user_id,case_id,task_id,template_code,channel,title,body)
SELECT pg_temp.acms_id('notification',i),pg_temp.acms_id('user',i),pg_temp.acms_id('case',i),pg_temp.acms_id('task',i),(ARRAY['TASK_ASSIGNED','APPROVAL_REQUIRED','CASE_STAGE_UPDATED','DUE_DATE_REMINDER'])[((i-1)%4)+1],'in_app','Case update: '||lpad(i::text,4,'0'),'A case task or stage requires review. Sign in to view the authorized case record.' FROM generate_series(1,100)i ON CONFLICT DO NOTHING;
INSERT INTO iam.notification_deliveries(delivery_id,notification_id,attempted_at,status,provider_reference)
SELECT pg_temp.acms_id('delivery',i),pg_temp.acms_id('notification',i),now(),(ARRAY['sent','sent','queued'])[((i-1)%3)+1],'LOCAL-'||lpad(i::text,5,'0') FROM generate_series(1,100)i ON CONFLICT DO NOTHING;

INSERT INTO integration.systems(system_id,code,name,system_type,base_url,auth_config_secret_ref,is_active)
SELECT pg_temp.acms_id('system',i),'GOV-SYS-'||lpad(i::text,3,'0'),(ARRAY['Judicial Case Status','Government HR Directory','Treasury Records','Public Grievance Portal','State Data Exchange','Department Registry','Digital Signature Service','SMS Gateway','Email Relay','Legacy Crime Database'])[((i-1)%10)+1]||' connector '||lpad(i::text,3,'0'),'configured_connector','https://integration.example.invalid/'||i,'secret-manager/acb/connector/'||i,true FROM generate_series(1,100)i ON CONFLICT DO NOTHING;
INSERT INTO integration.exchange_events(exchange_id,system_id,direction,operation,correlation_id,occurred_at,status,request_hash,response_hash,error_code)
SELECT pg_temp.acms_id('exchange',i),pg_temp.acms_id('system',i),(ARRAY['inbound','outbound'])[((i-1)%2)+1],(ARRAY['case_status_query','employee_lookup','document_reference','health_check'])[((i-1)%4)+1],pg_temp.acms_id('correlation',i),now()-interval '1 day',(ARRAY['success','success','retry'])[((i-1)%3)+1],md5('request'||i),md5('response'||i),CASE WHEN i%3=0 THEN 'RETRYABLE_TIMEOUT' END FROM generate_series(1,100)i ON CONFLICT DO NOTHING;
INSERT INTO integration.migration_batches(batch_id,source_system,started_at,finished_at,status,records_read,records_loaded,records_rejected,started_by)
SELECT pg_temp.acms_id('batch',i),'ACB_LEGACY_DB',now()-interval '2 days',now()-interval '2 days'+interval '10 minutes','completed',1000+i,995+i,5,pg_temp.acms_id('user',i) FROM generate_series(1,100)i ON CONFLICT DO NOTHING;
INSERT INTO integration.legacy_records(legacy_record_id,batch_id,source_table,source_key,target_table,target_id,source_hash,status,validation_errors)
SELECT pg_temp.acms_id('legacy_record',i),pg_temp.acms_id('batch',i),'LEGACY_CASES','CASE-'||lpad(i::text,6,'0'),'casework.cases',pg_temp.acms_id('case',i),md5('legacy-source'||i),(ARRAY['loaded','loaded','needs_review'])[((i-1)%3)+1],CASE WHEN i%3=0 THEN jsonb_build_array('Legacy date needs operator validation') ELSE '[]'::jsonb END FROM generate_series(1,100)i ON CONFLICT DO NOTHING;
INSERT INTO audit.events(audit_event_id,actor_user_id,action,resource_type,resource_id,case_id,request_id,source_ip,before_data,after_data,reason,result)
SELECT pg_temp.acms_id('audit',i),pg_temp.acms_id('user',i),(ARRAY['view','update','download','assign','approve'])[((i-1)%5)+1],'case',pg_temp.acms_id('case',i),pg_temp.acms_id('case',i),pg_temp.acms_id('request',i),('198.51.100.'||((i-1)%250+1))::inet,NULL,jsonb_build_object('event_no',i),'Authorized casework activity','success' FROM generate_series(1,100)i ON CONFLICT DO NOTHING;
