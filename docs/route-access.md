# Every route and every rank

`RouteTableTest` reads this file. It tries every route as every rank and signed out, and fails if a route is missing here or a rule differs.
The access rules are **demo assumptions**, not confirmed by ACB.

| Word | Meaning |
|---|---|
| yes | Allowed |
| no | Refused: 403 for the wrong rank, 401 when signed out |
| cases | Allowed, but only for cases this user can open. Other cases are left out, or look like missing ones |
| assigned | Allowed only for cases assigned to this user |
| own unit, own drafts | Allowed only for this user's own unit or drafts |
| system | Sign-in, user, agent, legal-section and search-index entries only. Never a case or an AI question |

The two demo-user routes work only when the passwordless picker is on. Otherwise they answer 404. A user with a temporary password can only change it or sign out.

A Discreet Enquiry counts as a case the user can open only for DG, ADG, the assigned officer and that officer's supervisor.

Closure is asked for by the investigating officer, and decided by an SP or above who is not that officer. A closed case is read-only for everybody.

An evidence item follows its case. Its holder, or DSP to SP, can send it, and only the receiver can confirm it.

A complaint linked to a case follows that case. An unlinked one is open to DG, ADG, the person who entered it, and the receiving unit or area. The person who entered it and registering officers of the receiving unit can correct it.

## Before sign-in

| Route | DG | ADG | IG | DIG | SP | ADDITIONAL_SP | DSP | INSPECTOR | SUB_INSPECTOR | ADMINISTRATOR | Signed out |
|---|---|---|---|---|---|---|---|---|---|---|---|
| `GET /api/health` | yes | yes | yes | yes | yes | yes | yes | yes | yes | yes | yes |
| `GET /api/auth/me` | yes | yes | yes | yes | yes | yes | yes | yes | yes | yes | yes |
| `GET /api/auth/demo-users` | yes | yes | yes | yes | yes | yes | yes | yes | yes | yes | yes |
| `POST /api/auth/login` | yes | yes | yes | yes | yes | yes | yes | yes | yes | yes | yes |
| `POST /api/auth/demo-login` | yes | yes | yes | yes | yes | yes | yes | yes | yes | yes | yes |
| `POST /api/auth/logout` | yes | yes | yes | yes | yes | yes | yes | yes | yes | yes | yes |

## Any signed-in user

| Route | DG | ADG | IG | DIG | SP | ADDITIONAL_SP | DSP | INSPECTOR | SUB_INSPECTOR | ADMINISTRATOR | Signed out |
|---|---|---|---|---|---|---|---|---|---|---|---|
| `POST /api/auth/password` | yes | yes | yes | yes | yes | yes | yes | yes | yes | yes | no |
| `GET /api/profile` | yes | yes | yes | yes | yes | yes | yes | yes | yes | yes | no |
| `PUT /api/profile/contact` | yes | yes | yes | yes | yes | yes | yes | yes | yes | yes | no |
| `PUT /api/profile/settings` | yes | yes | yes | yes | yes | yes | yes | yes | yes | yes | no |
| `GET /api/profile/photo` | yes | yes | yes | yes | yes | yes | yes | yes | yes | yes | no |
| `POST /api/profile/photo` | yes | yes | yes | yes | yes | yes | yes | yes | yes | yes | no |
| `DELETE /api/profile/photo` | yes | yes | yes | yes | yes | yes | yes | yes | yes | yes | no |
| `GET /api/meta` | yes | yes | yes | yes | yes | yes | yes | yes | yes | yes | no |
| `GET /api/training` | yes | yes | yes | yes | yes | yes | yes | yes | yes | yes | no |

## Case content

| Route | DG | ADG | IG | DIG | SP | ADDITIONAL_SP | DSP | INSPECTOR | SUB_INSPECTOR | ADMINISTRATOR | Signed out |
|---|---|---|---|---|---|---|---|---|---|---|---|
| `GET /api/dashboard` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `GET /api/cases` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `GET /api/cases/{caseId}` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `GET /api/complaints/{id}` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `GET /api/workflow` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `GET /api/reports` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `POST /api/reports/run` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `POST /api/reports/file/{format}` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `GET /api/reports/ready/{runId}` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `POST /api/reports/saved` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `PUT /api/reports/saved/{id}` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `DELETE /api/reports/saved/{id}` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `POST /api/drafts/{id}/file` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `GET /api/templates` | yes | yes | yes | yes | yes | yes | yes | yes | yes | no | no |
| `GET /api/templates/fields` | yes | yes | yes | yes | yes | yes | yes | yes | yes | no | no |
| `POST /api/templates` | yes | yes | yes | yes | yes | yes | yes | yes | yes | no | no |
| `GET /api/templates/{id}` | yes | yes | yes | yes | yes | yes | yes | yes | yes | no | no |
| `GET /api/templates/{id}/file` | yes | yes | yes | yes | yes | yes | yes | yes | yes | no | no |
| `POST /api/templates/{id}/versions` | yes | yes | yes | yes | yes | yes | yes | yes | yes | no | no |
| `PUT /api/templates/{id}/places` | yes | yes | yes | yes | yes | yes | yes | yes | yes | no | no |
| `DELETE /api/templates/{id}` | yes | yes | yes | yes | yes | yes | yes | yes | yes | no | no |
| `GET /api/default-templates` | no | no | no | no | no | no | no | no | no | yes | no |
| `GET /api/default-templates/fields` | no | no | no | no | no | no | no | no | no | yes | no |
| `POST /api/default-templates` | no | no | no | no | no | no | no | no | no | yes | no |
| `GET /api/default-templates/{id}` | no | no | no | no | no | no | no | no | no | yes | no |
| `GET /api/default-templates/{id}/file` | no | no | no | no | no | no | no | no | no | yes | no |
| `POST /api/default-templates/{id}/versions` | no | no | no | no | no | no | no | no | no | yes | no |
| `PUT /api/default-templates/{id}/places` | no | no | no | no | no | no | no | no | no | yes | no |
| `DELETE /api/default-templates/{id}` | no | no | no | no | no | no | no | no | no | yes | no |
| `GET /api/documents` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `GET /api/documents/{id}` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `GET /api/evidence/{id}` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `GET /api/cases/{caseId}/files/{documentId}` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `GET /api/evidence/{id}/file` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `GET /api/evidence/{id}/preview` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `POST /api/evidence/{id}/verify` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `GET /api/ai/search/filters` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `POST /api/ai/search` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `POST /api/ai/search/answer` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `POST /api/ai/search/report` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `POST /api/ai/search/states` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `GET /api/ai/chats` | yes | yes | yes | yes | yes | yes | yes | yes | yes | no | no |
| `GET /api/ai/chats/{id}` | yes | yes | yes | yes | yes | yes | yes | yes | yes | no | no |
| `PUT /api/ai/chats/{id}` | yes | yes | yes | yes | yes | yes | yes | yes | yes | no | no |
| `DELETE /api/ai/chats/{id}` | yes | yes | yes | yes | yes | yes | yes | yes | yes | no | no |
| `POST /api/ai/analytics` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `GET /api/figures/options` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `POST /api/figures/overview` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `POST /api/figures` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `POST /api/figures/shown` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `POST /api/figures/cases` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `POST /api/figures/download` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |

## Documents written in the app

Who can change the case can write a document for it. The DG can too, and an ADG reviews it. Only its author, its reviewer and an officer who took over see a draft. To others it looks like a missing one. An approved document follows its case.

| Route | DG | ADG | IG | DIG | SP | ADDITIONAL_SP | DSP | INSPECTOR | SUB_INSPECTOR | ADMINISTRATOR | Signed out |
|---|---|---|---|---|---|---|---|---|---|---|---|
| `GET /api/cases/{caseId}/draft-options` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `POST /api/cases/{caseId}/drafts` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `GET /api/drafts` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `GET /api/drafts/{id}` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `PUT /api/drafts/{id}` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `GET /api/drafts/{id}/versions` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `POST /api/drafts/{id}/versions` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `GET /api/drafts/{id}/versions/{no}` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `POST /api/drafts/{id}/versions/{no}/restore` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `GET /api/drafts/{id}/check` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `POST /api/drafts/{id}/case-seen` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `GET /api/cases/{caseId}/summary` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `POST /api/cases/{caseId}/summary` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `POST /api/drafts/{id}/sections/{key}/write` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `POST /api/drafts/{id}/suggest` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `PUT /api/drafts/{id}/signatory` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `POST /api/drafts/{id}/signatory/confirm` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `POST /api/drafts/{id}/change` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `POST /api/drafts/{id}/comments` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `POST /api/drafts/{id}/comments/{commentId}/resolve` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `POST /api/drafts/{id}/send` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `POST /api/drafts/{id}/decision` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `GET /api/drafts/{id}/file` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |

## Changing a case

| Route | DG | ADG | IG | DIG | SP | ADDITIONAL_SP | DSP | INSPECTOR | SUB_INSPECTOR | ADMINISTRATOR | Signed out |
|---|---|---|---|---|---|---|---|---|---|---|---|
| `PATCH /api/cases/{caseId}` | assigned | assigned | assigned | assigned | cases | cases | cases | assigned | assigned | no | no |
| `POST /api/cases/{caseId}/stage` | assigned | assigned | assigned | assigned | cases | cases | cases | assigned | assigned | no | no |
| `POST /api/cases/{caseId}/assignment` | cases | cases | no | no | cases | cases | cases | no | no | no | no |
| `POST /api/cases/{caseId}/tasks` | assigned | assigned | assigned | assigned | cases | cases | cases | assigned | assigned | no | no |
| `PATCH /api/tasks/{id}` | assigned | assigned | assigned | assigned | cases | cases | cases | assigned | assigned | no | no |
| `POST /api/cases/{caseId}/notes` | assigned | assigned | assigned | assigned | cases | cases | cases | assigned | assigned | no | no |
| `POST /api/cases/{caseId}/evidence` | assigned | assigned | assigned | assigned | cases | cases | cases | assigned | assigned | no | no |
| `POST /api/cases/{caseId}/evidence/finished` | assigned | assigned | assigned | assigned | cases | cases | cases | assigned | assigned | no | no |
| `POST /api/cases/{caseId}/deadline` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `POST /api/cases/{caseId}/escalations` | assigned | assigned | assigned | assigned | cases | cases | cases | assigned | assigned | no | no |
| `POST /api/escalations/{id}/answer` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `POST /api/evidence/{id}/transfers` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `POST /api/evidence/{id}/transfers/{transferId}/confirm` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `POST /api/evidence/{id}/transfers/{transferId}/cancel` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `POST /api/evidence/{id}/outside` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `POST /api/evidence/{id}/outside/{transferId}/return` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `POST /api/evidence/{id}/withdraw` | assigned | assigned | assigned | assigned | cases | cases | cases | assigned | assigned | no | no |
| `POST /api/cases/{caseId}/closure` | assigned | assigned | assigned | assigned | assigned | assigned | assigned | assigned | assigned | no | no |
| `POST /api/cases/{caseId}/closure/decision` | cases | cases | cases | cases | cases | no | no | no | no | no | no |
| `POST /api/cases/{caseId}/reopening` | cases | cases | cases | cases | no | no | no | no | no | no | no |
| `PUT /api/cases/{caseId}/registration` | assigned | assigned | assigned | assigned | cases | cases | cases | assigned | assigned | no | no |
| `PUT /api/cases/{caseId}/court-result` | assigned | assigned | assigned | assigned | cases | cases | cases | assigned | assigned | no | no |
| `PUT /api/cases/{caseId}/municipality` | assigned | assigned | assigned | assigned | cases | cases | cases | assigned | assigned | no | no |
| `PUT /api/complaints/{id}` | assigned | assigned | assigned | assigned | cases | cases | cases | assigned | assigned | no | no |

## Registering a case

| Route | DG | ADG | IG | DIG | SP | ADDITIONAL_SP | DSP | INSPECTOR | SUB_INSPECTOR | ADMINISTRATOR | Signed out |
|---|---|---|---|---|---|---|---|---|---|---|---|
| `GET /api/registration/options` | yes | yes | yes | yes | yes | yes | yes | yes | yes | no | no |
| `POST /api/registration/check` | assigned | assigned | assigned | assigned | own unit | own unit | own unit | own unit | assigned | no | no |
| `GET /api/registration/complaints` | no | no | no | no | own unit | own unit | own unit | own unit | no | no | no |
| `GET /api/registration/drafts` | no | no | no | no | own drafts | own drafts | own drafts | own drafts | no | no | no |
| `GET /api/registration/drafts/{id}` | no | no | no | no | own drafts | own drafts | own drafts | own drafts | no | no | no |
| `POST /api/registration/drafts` | no | no | no | no | own drafts | own drafts | own drafts | own drafts | no | no | no |
| `PUT /api/registration/drafts/{id}` | no | no | no | no | own drafts | own drafts | own drafts | own drafts | no | no | no |
| `DELETE /api/registration/drafts/{id}` | no | no | no | no | own drafts | own drafts | own drafts | own drafts | no | no | no |
| `POST /api/registration/drafts/{id}/submit` | no | no | no | no | own drafts | own drafts | own drafts | own drafts | no | no | no |

## Bell and due dates

"Run overdue check now" answers 404 unless `OVERDUE_CHECK_BUTTON=true`.

| Route | DG | ADG | IG | DIG | SP | ADDITIONAL_SP | DSP | INSPECTOR | SUB_INSPECTOR | ADMINISTRATOR | Signed out |
|---|---|---|---|---|---|---|---|---|---|---|---|
| `GET /api/notifications` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `POST /api/notifications/read` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `POST /api/notifications/{id}/read` | cases | cases | cases | cases | cases | cases | cases | cases | cases | no | no |
| `POST /api/workflow/overdue-check` | yes | yes | yes | yes | yes | yes | yes | no | no | no | no |

## AI agents

| Route | DG | ADG | IG | DIG | SP | ADDITIONAL_SP | DSP | INSPECTOR | SUB_INSPECTOR | ADMINISTRATOR | Signed out |
|---|---|---|---|---|---|---|---|---|---|---|---|
| `GET /api/agents` | yes| yes| yes| yes| yes| yes| yes| yes| yes | no | no |
| `POST /api/agents/{id}/run` | yes| yes| yes| yes| yes| yes| yes| yes| yes | no | no |
| `PUT /api/agents/{id}/on` | yes| yes| yes| yes| yes| yes| yes| yes| yes | no | no |
| `GET /api/agents/runs` | yes| yes| yes| yes| yes| yes| yes| yes| yes | no | no |
| `GET /api/agents/runs/{id}` | yes| yes| yes| yes| yes| yes| yes| yes| yes | no | no |
| `POST /api/agents/runs/{id}/note` | yes| yes| yes| yes| yes| yes| yes| yes| yes | no | no |
| `GET /api/agents/setup` | no| no| no| no| no| no| no| no| no | yes | no |
| `POST /api/agents/describe` | no| no| no| no| no| no| no| no| no | yes | no |
| `POST /api/agents` | no| no| no| no| no| no| no| no| no | yes | no |
| `PUT /api/agents/{id}` | no| no| no| no| no| no| no| no| no | yes | no |
| `PUT /api/agents/{id}/active` | no| no| no| no| no| no| no| no| no | yes | no |
| `PUT /api/agents/limit` | no | no | no | no | no | no | no | no | no | yes | no |
| `GET /api/agents/mine` | yes | no | no | no | no | no | yes | yes | no | no | no |
| `POST /api/agents/mine/describe` | yes | no | no | no | no | no | yes | yes | no | no | no |
| `POST /api/agents/mine` | yes | no | no | no | no | no | yes | yes | no | no | no |
| `PUT /api/agents/mine/{id}` | yes | no | no | no | no | no | yes | yes | no | no | no |
| `DELETE /api/agents/mine/{id}` | yes | no | no | no | no | no | yes | yes | no | no | no |

Everybody sees only their own runs, and only the cases they can open at that moment. Another person's run looks like a missing one.
The `mine` routes are for an officer's own agents. Another person's own agent looks like a missing one on every route, for the administrator too.

## AI workflow rules

Only the DG sees which cases a rule fits and decides about it. The administrator sees no case and no number of cases.

An own rule (`/api/rules/mine`) is found only by its owner. For everybody else, also for the DG and the administrator, it does not exist (404). The administrator gets the number of own rules of each person, and can change the limit.

| Route | DG | ADG | IG | DIG | SP | ADDITIONAL_SP | DSP | INSPECTOR | SUB_INSPECTOR | ADMINISTRATOR | Signed out |
|---|---|---|---|---|---|---|---|---|---|---|---|
| `GET /api/rules/setup` | no| no| no| no| no| no| no| no| no | yes | no |
| `POST /api/rules/describe` | no| no| no| no| no| no| no| no| no | yes | no |
| `POST /api/rules` | no| no| no| no| no| no| no| no| no | yes | no |
| `PUT /api/rules/{id}` | no| no| no| no| no| no| no| no| no | yes | no |
| `PUT /api/rules/{id}/on` | no| no| no| no| no| no| no| no| no | yes | no |
| `GET /api/rules` | yes | no | no | no | no | no | no | no | no | no | no |
| `GET /api/rules/{id}/preview` | yes | no | no | no | no | no | no | no | no | no | no |
| `GET /api/rules/{id}/runs` | yes | no | no | no | no | no | no | no | no | no | no |
| `POST /api/rules/{id}/decision` | yes | no | no | no | no | no | no | no | no | no | no |
| `PUT /api/rules/{id}/director-on` | yes | no | no | no | no | no | no | no | no | no | no |
| `PUT /api/rules/limit` | no| no| no| no| no| no| no| no| no | yes | no |
| `GET /api/rules/mine` | yes | no | no | no | no | no | yes | yes | no | no | no |
| `POST /api/rules/mine/describe` | yes | no | no | no | no | no | yes | yes | no | no | no |
| `POST /api/rules/mine` | yes | no | no | no | no | no | yes | yes | no | no | no |
| `PUT /api/rules/mine/{id}` | yes | no | no | no | no | no | yes | yes | no | no | no |
| `PUT /api/rules/mine/{id}/on` | yes | no | no | no | no | no | yes | yes | no | no | no |
| `DELETE /api/rules/mine/{id}` | yes | no | no | no | no | no | yes | yes | no | no | no |
| `GET /api/rules/mine/{id}/runs` | yes | no | no | no | no | no | yes | yes | no | no | no |

## Audit

| Route | DG | ADG | IG | DIG | SP | ADDITIONAL_SP | DSP | INSPECTOR | SUB_INSPECTOR | ADMINISTRATOR | Signed out |
|---|---|---|---|---|---|---|---|---|---|---|---|
| `GET /api/audit` | cases | cases | no | no | no | no | no | no | no | system | no |

## Administration

| Route | DG | ADG | IG | DIG | SP | ADDITIONAL_SP | DSP | INSPECTOR | SUB_INSPECTOR | ADMINISTRATOR | Signed out |
|---|---|---|---|---|---|---|---|---|---|---|---|
| `GET /api/admin/users` | no | no | no | no | no | no | no | no | no | yes | no |
| `GET /api/admin/new-user-options` | no | no | no | no | no | no | no | no | no | yes | no |
| `POST /api/admin/users` | no | no | no | no | no | no | no | no | no | yes | no |
| `PUT /api/admin/users/{id}/supervisor` | no | no | no | no | no | no | no | no | no | yes | no |
| `PUT /api/admin/users/{id}/active` | no | no | no | no | no | no | no | no | no | yes | no |
| `POST /api/admin/users/{id}/temporary-password` | no | no | no | no | no | no | no | no | no | yes | no |
| `GET /api/admin/search-index` | no | no | no | no | no | no | no | no | no | yes | no |
| `POST /api/admin/search-index` | no | no | no | no | no | no | no | no | no | yes | no |
| `GET /api/routes` | no | no | no | no | no | no | no | no | no | yes | no |
| `GET /api/routes/openapi` | no | no | no | no | no | no | no | no | no | yes | no |
| `GET /api/migration` | no | no | no | no | no | no | no | no | no | yes | no |
| `GET /api/migration/sample` | no | no | no | no | no | no | no | no | no | yes | no |
| `POST /api/migration` | no | no | no | no | no | no | no | no | no | yes | no |
| `GET /api/migration/{id}` | no | no | no | no | no | no | no | no | no | yes | no |
| `PUT /api/migration/{id}/columns` | no | no | no | no | no | no | no | no | no | yes | no |
| `POST /api/migration/{id}/import` | no | no | no | no | no | no | no | no | no | yes | no |
| `POST /api/migration/{id}/undo` | no | no | no | no | no | no | no | no | no | yes | no |
| `DELETE /api/migration/{id}` | no | no | no | no | no | no | no | no | no | yes | no |
| `GET /api/legal-sections` | no | no | no | no | no | no | no | no | no | yes | no |
| `POST /api/legal-sections` | no | no | no | no | no | no | no | no | no | yes | no |
| `PATCH /api/legal-sections/{id}` | no | no | no | no | no | no | no | no | no | yes | no |
| `GET /api/time-limits` | no | no | no | no | no | no | no | no | no | yes | no |
| `PUT /api/time-limits/{step}` | no | no | no | no | no | no | no | no | no | yes | no |
| `GET /api/ai/chat-days` | no | no | no | no | no | no | no | no | no | yes | no |
| `PUT /api/ai/chat-days` | no | no | no | no | no | no | no | no | no | yes | no |
| `GET /api/pattern-limits` | no | no | no | no | no | no | no | no | no | yes | no |
| `PUT /api/pattern-limits/{code}` | no | no | no | no | no | no | no | no | no | yes | no |
