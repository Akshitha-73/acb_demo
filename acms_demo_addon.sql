-- ACMS demo add-on. ALL DATA IS FAKE. For local demo use only.
-- Run AFTER acb_postgresql_schema.sql and acms_realistic_seed_100.sql, once.
-- It changes nothing if it was already run (it stops with a message).
-- Part 1 corrects the 100 seed cases. Part 2 adds demo users, 12 demo cases and 9 documents.
-- Day limits and role permissions here are SAMPLES, not from the RFP or ACB.
BEGIN;
DO $$ BEGIN
 IF EXISTS(SELECT 1 FROM casework.cases WHERE case_no='DEMO-014') THEN RAISE EXCEPTION 'The demo add-on was already loaded. Nothing was changed.'; END IF;
 IF (SELECT count(*) FROM casework.cases WHERE case_no LIKE 'ACB/2026/%')<100 THEN RAISE EXCEPTION 'Run the schema file and the seed file first.'; END IF;
END $$;
CREATE OR REPLACE FUNCTION pg_temp.sid(ns text,n integer) RETURNS uuid LANGUAGE sql IMMUTABLE AS $f$ SELECT md5('acms-realistic:'||ns||':'||n::text)::uuid $f$;
CREATE OR REPLACE FUNCTION pg_temp.did(ns text,k text) RETURNS uuid LANGUAGE sql IMMUTABLE AS $f$ SELECT md5('acms-demo:'||ns||':'||k)::uuid $f$;

-- ===== PART 1: CORRECT THE SEED DATA =====
-- 1a. One set of sample day limits for every workflow.
UPDATE workflow.definition_steps SET default_sla=make_interval(days=>(ARRAY[7,7,10,10,5,45,60,30,30,180])[sequence_no]);

-- 1b. Use a workflow that matches the case type.
UPDATE workflow.case_stages cs SET step_id=ds.step_id
FROM casework.cases c, workflow.definition_steps ds
WHERE c.case_id=cs.case_id AND ds.stage_id=cs.stage_id
 AND ds.workflow_id=(SELECT workflow_id FROM workflow.definitions w WHERE w.applies_to_case_type_id=c.case_type_id ORDER BY code LIMIT 1);

-- 1c. Current stage: running if the case is open, completed if it is at Judgement.
UPDATE workflow.case_stages cs SET
 status=CASE WHEN s.is_terminal THEN 'completed' ELSE 'in_progress' END,
 completed_at=CASE WHEN s.is_terminal THEN now() END,
 outcome=CASE WHEN s.is_terminal THEN 'reviewed' END,
 due_at=cs.started_at+ds.default_sla
FROM ref.lifecycle_stages s, workflow.definition_steps ds WHERE s.stage_id=cs.stage_id AND ds.step_id=cs.step_id;

-- 1d. Add the earlier stages of each case, so average time per stage can be calculated.
CREATE TEMP TABLE hist ON COMMIT DROP AS
SELECT i,k,3+((i*7+k*5)%10) AS days,s.sequence_no AS cur FROM generate_series(1,100)i
JOIN casework.cases c ON c.case_id=pg_temp.sid('case',i) JOIN ref.lifecycle_stages s ON s.stage_id=c.current_stage_id
CROSS JOIN generate_series(1,9)k WHERE k<s.sequence_no;
INSERT INTO workflow.case_stages(case_stage_id,case_id,step_id,stage_id,status,started_at,completed_at,due_at,owner_user_id,owner_unit_id,outcome,notes)
SELECT pg_temp.did('seed_stage',h.i||'-'||h.k),cs.case_id,ds2.step_id,ds2.stage_id,'completed',
 cs.started_at-make_interval(days=>(SELECT sum(x.days)::int FROM hist x WHERE x.i=h.i AND x.k>=h.k)),
 cs.started_at-make_interval(days=>(SELECT coalesce(sum(x.days),0)::int FROM hist x WHERE x.i=h.i AND x.k>h.k)),
 cs.started_at-make_interval(days=>(SELECT sum(x.days)::int FROM hist x WHERE x.i=h.i AND x.k>=h.k))+ds2.default_sla,
 cs.owner_user_id,cs.owner_unit_id,'reviewed','Earlier stage, fictional'
FROM hist h JOIN workflow.case_stages cs ON cs.case_stage_id=pg_temp.sid('case_stage',h.i)
JOIN workflow.definition_steps ds ON ds.step_id=cs.step_id
JOIN workflow.definition_steps ds2 ON ds2.workflow_id=ds.workflow_id AND ds2.sequence_no=h.k;

-- 1e. Case status, opening date and closing date now follow the stage.
UPDATE casework.cases c SET
 status=CASE WHEN s.sequence_no=10 THEN 'disposed' WHEN s.sequence_no=9 THEN 'court_filing' WHEN s.sequence_no=8 THEN 'chargesheet_preparation' WHEN s.sequence_no=7 THEN 'investigation' ELSE 'registered' END,
 opened_at=x.first,registered_at=x.first,closed_at=CASE WHEN s.sequence_no=10 THEN now() END
FROM ref.lifecycle_stages s,(SELECT case_id,min(started_at) AS first FROM workflow.case_stages GROUP BY case_id)x
WHERE s.stage_id=c.current_stage_id AND x.case_id=c.case_id AND c.case_no LIKE 'ACB/2026/%';
-- Closed cases get closing dates spread over their last stage.
UPDATE casework.cases c SET closed_at=cs.started_at+(now()-cs.started_at)/2 FROM workflow.case_stages cs JOIN ref.lifecycle_stages s USING(stage_id)
WHERE cs.case_id=c.case_id AND s.is_terminal AND c.status='disposed';
UPDATE workflow.case_stages cs SET completed_at=c.closed_at FROM casework.cases c,ref.lifecycle_stages s WHERE c.case_id=cs.case_id AND s.stage_id=cs.stage_id AND s.is_terminal AND c.status='disposed';
UPDATE workflow.escalations e SET status='resolved',resolved_at=now(),resolution=coalesce(resolution,'Resolved') FROM casework.cases c WHERE c.case_id=e.case_id AND (e.status='resolved' OR c.status='disposed');

-- 1f. Inspectors are the investigating officers.
UPDATE casework.case_assignments a SET user_id=pg_temp.sid('user',((i-1)%10)*10+8),assignment_role='investigating_officer'
FROM generate_series(1,100)i WHERE a.assignment_id=pg_temp.sid('assignment',i);

-- 1g. DG and ADG see everything. Middle ranks see their unit and all units under it.
UPDATE iam.user_jurisdictions j SET scope_mode='descendants',unit_id=CASE WHEN r.code IN('DG','ADG') THEN pg_temp.sid('unit',1) ELSE j.unit_id END
FROM iam.user_roles ur JOIN iam.roles r USING(role_id) WHERE ur.user_id=j.user_id AND r.code IN('DG','ADG','IG','DIG','SP','ADDITIONAL_SP','DSP');

-- 1h. Sample permissions.
DELETE FROM iam.role_permissions;
INSERT INTO iam.role_permissions(role_id,permission_id)
SELECT r.role_id,p.permission_id FROM iam.roles r CROSS JOIN iam.permissions p WHERE
 CASE WHEN r.code='ADMINISTRATOR' THEN p.resource IN('user','configuration','department','location','audit','migration') AND (p.resource<>'audit' OR p.action='read')
      WHEN p.resource IN('user','configuration','migration') THEN false
      WHEN p.resource='audit' THEN p.action='read' AND r.code IN('DG','ADG')
      WHEN r.code IN('INSPECTOR','SUB_INSPECTOR') THEN p.action IN('read','create','update')
      ELSE true END;

-- ===== PART 2: DEMO DATA =====
INSERT INTO org.units(unit_id,parent_unit_id,unit_code,unit_name,unit_type)
SELECT pg_temp.did('unit',x),pg_temp.sid('unit',1),'DEMO-RANGE-'||x,'Demo Range '||x,'range' FROM unnest(ARRAY['A','B','C'])x;
CREATE TEMP TABLE du(login,name,role,unit,scope) ON COMMIT DROP AS VALUES
 ('demo.dg','Demo Director General','DG',NULL,'descendants'),('demo.range.a','Demo Range Officer A','SP','A','descendants'),
 ('demo.io1','Demo Investigating Officer 1','INSPECTOR','A','unit_only'),('demo.io2','Demo Investigating Officer 2','INSPECTOR','A','unit_only'),
 ('demo.io3','Demo Investigating Officer 3','INSPECTOR','B','unit_only'),('demo.io4','Demo Investigating Officer 4','INSPECTOR','C','unit_only');
INSERT INTO iam.users(user_id,login_name,employee_no,display_name,email,home_unit_id)
SELECT pg_temp.did('user',login),login,upper(login),name,login||'@acb.example.invalid',coalesce(pg_temp.did('unit',unit),pg_temp.sid('unit',1)) FROM du;
INSERT INTO iam.user_roles(user_role_id,user_id,role_id,unit_id)
SELECT pg_temp.did('userrole',login),pg_temp.did('user',login),r.role_id,coalesce(pg_temp.did('unit',unit),pg_temp.sid('unit',1)) FROM du JOIN iam.roles r ON r.code=du.role;
-- Inspectors get no area access. They see only the cases assigned to them.
INSERT INTO iam.user_jurisdictions(grant_id,user_id,unit_id,scope_mode)
SELECT pg_temp.did('grant',login),pg_temp.did('user',login),coalesce(pg_temp.did('unit',unit),pg_temp.sid('unit',1)),scope FROM du WHERE role<>'INSPECTOR';

CREATE TEMP TABLE dc(no,type,rng,io,seq,days,about) ON COMMIT DROP AS VALUES
 ('DEMO-014','TRAP','A',1,7,0,'Bribe demanded to release a building permit'),('DEMO-013','REGULAR_ENQUIRY','A',1,7,74,'Irregular purchase of office equipment'),
 ('DEMO-012','DA','B',3,7,92,'Assets do not match declared income'),('DEMO-011','TRAP','A',2,6,52,'Bribe demanded for a land record copy'),
 ('DEMO-010','SURPRISE_CHECK','C',4,4,6,'Cash found during an office check'),('DEMO-009','DISCREET_ENQUIRY','B',3,2,3,'Complaint about tender favouritism'),
 ('DEMO-008','CRIMINAL_MISCONDUCT','A',1,8,22,'False entries in a works register'),('DEMO-007','TRAP','C',4,9,35,'Bribe demanded for a licence renewal'),
 ('DEMO-006','TRAP','B',3,3,4,'Bribe demanded for a water connection'),('DEMO-005','REGULAR_ENQUIRY','C',4,1,2,'Delay in processing subsidy claims'),
 ('DEMO-004','DA','A',2,9,19,'Undeclared property purchase'),('DEMO-003','TRAP','A',1,10,30,'Bribe demanded for a trade permit');
-- DEMO-014 uses the fixed dates written in its documents. Other cases count back from today.
CREATE TEMP TABLE ds0 ON COMMIT DROP AS
SELECT dc.no,k,CASE WHEN dc.no='DEMO-014' THEN (ARRAY['2026-10-13','2026-10-14','2026-10-15','2026-10-16','2026-10-23','2026-11-10','2026-11-13'])[k]::timestamptz
 ELSE date_trunc('day',now())-make_interval(days=>dc.days+(dc.seq-k)*6) END AS st FROM dc CROSS JOIN generate_series(1,10)k WHERE k<=dc.seq;
INSERT INTO casework.cases(case_id,case_no,case_type_id,primary_unit_id,opened_at,registered_at,closed_at,current_stage_id,status,title,summary,case_attributes,created_by)
SELECT pg_temp.did('case',dc.no),dc.no,t.case_type_id,pg_temp.did('unit',rng),f.st,f.st,CASE WHEN seq=10 THEN now()-interval '1 day' END,s.stage_id,
 CASE seq WHEN 10 THEN 'disposed' WHEN 9 THEN 'court_filing' WHEN 8 THEN 'chargesheet_preparation' WHEN 7 THEN 'investigation' ELSE 'registered' END,
 about,about||'. Fictional demo case.','{"synthetic":true,"demo":true}',pg_temp.did('user','demo.io'||io)
FROM dc JOIN ref.case_types t ON t.code=dc.type JOIN ref.lifecycle_stages s ON s.sequence_no=dc.seq JOIN ds0 f ON f.no=dc.no AND f.k=1;
INSERT INTO workflow.case_stages(case_stage_id,case_id,step_id,stage_id,status,started_at,completed_at,due_at,owner_user_id,owner_unit_id)
SELECT pg_temp.did('stage',dc.no||'-'||d.k),pg_temp.did('case',dc.no),ds.step_id,ds.stage_id,
 CASE WHEN d.k<dc.seq OR dc.seq=10 THEN 'completed' ELSE 'in_progress' END,d.st,
 CASE WHEN d.k<dc.seq THEN n.st WHEN dc.seq=10 THEN now()-interval '1 day' END,d.st+ds.default_sla,pg_temp.did('user','demo.io'||dc.io),pg_temp.did('unit',dc.rng)
FROM ds0 d JOIN dc ON dc.no=d.no LEFT JOIN ds0 n ON n.no=d.no AND n.k=d.k+1 JOIN ref.case_types t ON t.code=dc.type
JOIN workflow.definition_steps ds ON ds.sequence_no=d.k AND ds.workflow_id=(SELECT workflow_id FROM workflow.definitions w WHERE w.applies_to_case_type_id=t.case_type_id ORDER BY code LIMIT 1);
INSERT INTO casework.case_assignments(assignment_id,case_id,user_id,assignment_role,assigned_unit_id,assigned_by,reason)
SELECT pg_temp.did('assign',no),pg_temp.did('case',no),pg_temp.did('user','demo.io'||io),'investigating_officer',pg_temp.did('unit',rng),pg_temp.did('user','demo.dg'),'Demo assignment' FROM dc;
INSERT INTO casework.case_parties(party_id,case_id,party_type,role_in_case,person_name)
SELECT pg_temp.did('party',no),pg_temp.did('case',no),'complainant','complainant','Sample complainant' FROM dc;

CREATE TEMP TABLE dd(id,no,title,dtype,lang) ON COMMIT DROP AS VALUES
('D1','DEMO-014','Complaint','complaint_copy','en'),
('D2','DEMO-014','Trap proceedings','office_note','en'),
('D3','DEMO-014','Witness list','office_note','en'),
('D4','DEMO-014','Notice','correspondence','en'),
('D5','DEMO-014','Case diary','office_note','en'),
('D6','DEMO-014','Test report','enquiry_report','en'),
('D7','DEMO-014','Witness 4 statement','statement','te'),
('D8','DEMO-014','Complainant additional statement','statement','te'),
('D9','DEMO-012','Asset statement','enquiry_report','en');
CREATE TEMP TABLE dp(id,page,body) ON COMMIT DROP AS VALUES
('D1',1,'Date: 13 October 2026
Complainant: Sample complainant (Witness 1)
Against: Office assistant, permit office

I applied for a building permit on 16 September 2026. All papers were given on that day.

On 12 October 2026 I went to the permit office to ask about my application. The office assistant asked me for ₹10,000 to release the permit. He said the file would not move without the money.

I do not want to pay a bribe. I request the Bureau to take action.'),
('D2',1,'Preparation
Date: 15 October 2026, 9:00 am
Place: Range A office

The complainant brought ₹10,000 in twenty notes of ₹500. The numbers of the notes were written down in front of two mediators, Witness 2 and Witness 3. Marking powder was applied to the notes.

The complainant was told to hand over the money only if the office assistant asked for it again.'),
('D2',2,'Team
Officer in charge: Investigating Officer 1 (IO 1)
Mediators: Witness 2 and Witness 3
Complainant: Witness 1

The team left the Range A office at 10:30 am. The complainant was told to give a signal by calling the officer in charge after handing over the money.'),
('D2',3,'The trap
The trap was laid on 15 October 2026 at 11:20 am at the permit office.

The office assistant asked for the money and took it from the complainant. After the signal, the team entered the room.

The marked notes were recovered from the desk drawer of the office assistant. The note numbers matched the list made earlier. A hand-wash sample was taken and sealed.'),
('D3',1,'Witnesses
Witness 1: the complainant
Witness 2: mediator, present at the trap
Witness 3: mediator, present at the trap
Witness 4: clerk in the permit office
Witness 5: owner of a shop near the permit office'),
('D3',2,'Status of statements on 18 November 2026
Five witnesses are listed.

Witness 1: statement recorded on 17 October 2026
Witness 2: statement recorded on 19 October 2026
Witness 3: no statement recorded
Witness 4: statement recorded on 30 October 2026
Witness 5: no statement recorded'),
('D4',1,'Date: 4 November 2026
To: Witness 5
From: Investigating Officer 1

You are called to give a statement in case DEMO-014. Please come to the Range A office within seven days of this notice.

Office note, 18 November 2026: No reply is on file.'),
('D5',1,'Entry 1
Date: 16 October 2026

The case was registered. Investigating Officer 1 was assigned.'),
('D5',2,'Entry 2
Date: 17 October 2026

The statement of Witness 1 was recorded.'),
('D5',3,'Entry 3
Date: 19 October 2026

The statement of Witness 2 was recorded. Witness 3 was travelling and could not come.'),
('D5',4,'Entry 4
Date: 21 October 2026

The sealed hand-wash sample was sent to the laboratory.'),
('D5',5,'Entry 5
Date: 23 October 2026

A press note was issued. No names were given in it.'),
('D5',6,'Entry 6
Date: 28 October 2026

The test report was received from the laboratory and added to the file.'),
('D5',7,'Entry 7
Date: 30 October 2026

The statement of Witness 4 was recorded in Telugu.'),
('D5',8,'Entry 8
Date: 4 November 2026

A notice was sent to Witness 5.'),
('D5',9,'Entry 9
Date: 10 November 2026

A letter was sent to the Government with the details of the case.'),
('D5',10,'Entry 10
Date: 13 November 2026

The case moved to the Investigation stage.'),
('D5',11,'Entry 11
Date: 18 November 2026

The permit register was seized and compared with the complaint. The file did not move from 16 September to 12 October 2026. This is a delay of 26 days, and no reason was written in the register.'),
('D6',1,'Date: 27 October 2026
Sample: hand-wash sample of the office assistant, sealed on 15 October 2026

Condition of the seal: not broken
Result: The hand-wash test of the office assistant was positive for the marking powder.'),
('D7',1,'తేదీ: 30 అక్టోబర్ 2026
సాక్షి 4: అనుమతి కార్యాలయంలో గుమస్తా

నేను అనుమతి కార్యాలయంలో పని చేస్తున్నాను. ఫిర్యాదుదారుడి దరఖాస్తును నేను పరిశీలించాను.

20 సెప్టెంబర్ 2026 నాటికి అన్ని పత్రాలు సరిగ్గా ఉన్నాయి. ఆ రోజే ఫైల్‌ను ఆఫీస్ అసిస్టెంట్‌కు ఇచ్చాను.

ఫైల్ ఎందుకు ఆగిపోయిందో ఆఫీస్ అసిస్టెంట్ నాకు చెప్పలేదు.'),
('D8',1,'తేదీ: 17 అక్టోబర్ 2026
సాక్షి 1: ఫిర్యాదుదారుడు

12 అక్టోబర్ 2026న ఆఫీస్ అసిస్టెంట్ నన్ను ₹10,000 అడిగాడు. అప్పుడు గదిలో మరెవరూ లేరు.

15 అక్టోబర్ 2026న అతను మళ్ళీ డబ్బు అడిగాడు. నేను డబ్బు ఇచ్చాను. అతను ఆ డబ్బును తన డెస్క్ డ్రాయర్‌లో పెట్టాడు.'),
('D9',1,'Date: 24 September 2026
Case: DEMO-012, Range B
Officer: Investigating Officer 3

Income declared by the employee: ₹40 lakh
Value of assets found: ₹95 lakh
Assets found: one house, one plot of land and two vehicles

The employee has been asked to explain the difference of ₹55 lakh.');
INSERT INTO docs.documents(document_id,case_id,document_type,title,classification,uploaded_by)
SELECT pg_temp.did('doc',id),pg_temp.did('case',no),dtype,title,'restricted',pg_temp.did('user',CASE no WHEN 'DEMO-012' THEN 'demo.io3' ELSE 'demo.io1' END) FROM dd;
INSERT INTO docs.document_versions(document_version_id,document_id,version_no,storage_key,original_filename,mime_type,size_bytes,sha256,ocr_status,metadata)
SELECT pg_temp.did('ver',dd.id),pg_temp.did('doc',dd.id),1,'demo/'||no||'/'||dd.id||'.txt',no||'_'||dd.id||'_'||replace(title,' ','_')||'.txt','text/plain',octet_length(t.x),encode(sha256(convert_to(t.x,'UTF8')),'hex'),'complete',
 jsonb_build_object('language',lang,'synthetic',true,'pages',t.n)
FROM dd JOIN (SELECT id,string_agg(body,E'\n\n' ORDER BY page) x,count(*) n FROM dp GROUP BY id)t ON t.id=dd.id;
UPDATE docs.documents d SET current_version_id=pg_temp.did('ver',dd.id) FROM dd WHERE d.document_id=pg_temp.did('doc',dd.id);
-- One row per page. Not indexed yet: the application must index them into Chroma.
INSERT INTO docs.text_chunks(chunk_id,document_version_id,chunk_no,page_from,page_to,text_content,text_hash)
SELECT pg_temp.did('chunk',id||'-'||page),pg_temp.did('ver',id),page,page,page,body,md5(body) FROM dp;
INSERT INTO docs.evidence_items(evidence_id,case_id,evidence_no,evidence_type,description,collected_at,collected_by)
SELECT pg_temp.did('ev',n::text),pg_temp.did('case','DEMO-014'),'DEMO-EV-'||n,t,x,d::timestamptz,pg_temp.did('user','demo.io1') FROM (VALUES
 (1,'physical_record','Marked notes, ₹10,000','2026-10-15'),(2,'physical_record','Sealed hand-wash sample','2026-10-15'),(3,'documentary','Permit register','2026-11-18'))v(n,t,x,d);
COMMIT;
