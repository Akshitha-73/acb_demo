package in.ac.ap.acms.drafting;

import in.ac.ap.acms.Problem;
import in.ac.ap.acms.access.AuditLog;
import in.ac.ap.acms.access.CaseAccess;
import in.ac.ap.acms.drafting.DraftService.Draft;
import in.ac.ap.acms.workflow.NotificationService;
import in.ac.ap.acms.workflow.NotificationService.Code;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/**
 * Whose name and rank are printed under a document. This is not a digital signature. The rules are demo assumptions, see docs/decisions.md.
 * A name is printed only if that person wrote the document, approves it, or has confirmed it in the app.
 */
@Service
public class DraftSigning {
    private final NamedParameterJdbcTemplate jdbc;
    private final CaseAccess access;
    private final AuditLog audit;
    private final DraftService drafts;
    private final NotificationService notifications;

    DraftSigning(NamedParameterJdbcTemplate jdbc, CaseAccess access, AuditLog audit, DraftService drafts, NotificationService notifications) {
        this.jdbc = jdbc;
        this.access = access;
        this.audit = audit;
        this.drafts = drafts;
        this.notifications = notifications;
    }

    /** The active users who may sign this document and can open its case. */
    List<CaseAccess.Person> allowed(DraftType type, UUID caseId) {
        List<CaseAccess.Person> people = new ArrayList<>();
        if (type != DraftType.PRESS_NOTE && type != DraftType.GOVERNMENT_LETTER) officer(caseId).ifPresent(people::add);
        if (type == DraftType.PRESS_NOTE || type == DraftType.OTHER_DOCUMENT) access.seniorOfficers(caseId).stream().filter(p -> access.hasRank(p.userId(), "DSP")).forEach(people::add);
        if (type == DraftType.PRESS_NOTE || type == DraftType.GOVERNMENT_LETTER) access.directors().stream().filter(p -> access.hasRank(p.userId(), "DG")).forEach(people::add);
        return people.stream().distinct().filter(p -> access.canReadCase(p.userId(), caseId)).toList();
    }

    private Optional<CaseAccess.Person> officer(UUID caseId) {
        return jdbc.query("""
                select u.user_id, u.display_name from casework.case_assignments a join iam.users u on u.user_id = a.user_id and u.is_active
                where a.case_id = :id and a.assignment_role = 'investigating_officer' and a.status = 'active' and a.effective_from <= now() and (a.effective_to is null or a.effective_to > now()) order by a.assigned_at desc limit 1
                """, Map.of("id", caseId), (r, i) -> new CaseAccess.Person(r.getObject(1, UUID.class), r.getString(2))).stream().findFirst();
    }

    private UUID officerId(UUID caseId) {
        return officer(caseId).map(CaseAccess.Person::userId).orElse(null);
    }

    /** False after a reassignment, or if the person may no longer sign: then somebody must choose again. */
    boolean isChosen(Draft d) {
        return d.signatory() != null && Objects.equals(d.signatoryOfficer(), officerId(d.caseId())) && allowed(d.type(), d.caseId()).stream().anyMatch(p -> p.userId().equals(d.signatory()));
    }

    /** Name and rank, or null as long as that person has not agreed. approver: who approves now, or null. */
    String printed(Draft d, UUID approver) {
        if (d.signatoryLine() != null) return d.signatoryLine();
        return isChosen(d) && (d.signatory().equals(d.author()) || d.signatory().equals(approver) || d.signatoryConfirmed()) ? line(d.signatory()) : null;
    }

    private String line(UUID userId) {
        Map<String, Object> person = person(userId);
        return person.get("name") + "\n" + Objects.toString(person.get("rank"), "");
    }

    private Map<String, Object> person(UUID userId) {
        return jdbc.queryForMap("""
                select u.user_id::text id, u.display_name "name", (select r.name from iam.user_roles ur join iam.roles r using (role_id) where ur.user_id = u.user_id and ur.valid_from <= now() and (ur.valid_to is null or ur.valid_to > now()) order by r.name limit 1) rank
                from iam.users u where u.user_id = :id""", Map.of("id", userId));
    }

    /** What the page shows about the signatory. state: none, again (after a change), waiting (must confirm), approver (signs by approving) or ready. */
    Map<String, Object> view(UUID userId, Draft d) {
        Map<String, Object> view = new LinkedHashMap<>();
        boolean chosen = isChosen(d), done = d.status().equals("approved");
        view.put("printed", printed(d, null));
        view.put("state", done ? "ready" : d.signatory() == null ? "none" : !chosen ? "again" : printed(d, null) != null ? "ready" : d.signatory().equals(d.reviewer()) && d.status().equals("in_review") ? "approver" : "waiting");
        view.put("chosen", chosen && !done ? person(d.signatory()) : null);
        view.put("canChoose", mayChoose(userId, d));
        view.put("canConfirm", mustConfirm(userId, d));
        view.put("options", mayChoose(userId, d) ? allowed(d.type(), d.caseId()).stream().map(p -> person(p.userId())).toList() : List.of());
        return view;
    }

    private boolean mayChoose(UUID userId, Draft d) {
        return drafts.mayEdit(userId, d) || d.status().equals("in_review") && (drafts.isReviewer(userId, d) || drafts.isWriter(userId, d) && drafts.mayWrite(userId, d.caseId()));
    }

    private boolean mustConfirm(UUID userId, Draft d) {
        return d.status().equals("in_review") && userId.equals(d.signatory()) && !d.signatoryConfirmed() && !userId.equals(d.author()) && !drafts.isReviewer(userId, d) && isChosen(d);
    }

    @Transactional
    public void choose(UUID userId, UUID draftId, Object chosen) {
        drafts.open(userId, draftId);
        Draft d = drafts.find(draftId, true).orElseThrow();
        if (d.status().equals("approved")) throw new Problem(HttpStatus.CONFLICT, "document_locked", "This document is approved and locked");
        access.requireOpen(userId, d.caseId());
        if (!mayChoose(userId, d)) throw new Problem(HttpStatus.FORBIDDEN, "document_read_only", "You can read this document but not change it");
        CaseAccess.Person person = allowed(d.type(), d.caseId()).stream().filter(p -> p.userId().toString().equals(chosen)).findFirst()
                .orElseThrow(() -> new Problem(HttpStatus.BAD_REQUEST, "signatory_not_allowed", "This person may not sign this document"));
        jdbc.update("update docs.drafts set signatory_id = :who, signatory_officer_id = :officer, signatory_confirmed_at = case when cast(:self as boolean) then now() end where draft_id = :id",
                new MapSqlParameterSource("who", person.userId()).addValue("officer", officerId(d.caseId()), java.sql.Types.OTHER).addValue("self", person.userId().equals(userId)).addValue("id", draftId));
        if (d.open()) drafts.dropOldSignature(d);
        audit.record(userId, "choose_signatory", "document_draft", draftId, d.caseId(), null, Map.of("signatory", person.name()), "Signatory chosen. Name and rank only, not a digital signature.");
        askToConfirm(userId, drafts.find(draftId, false).orElseThrow());
    }

    /** A bell message for a signatory who neither wrote the document nor decides about it. */
    void askToConfirm(UUID actor, Draft d) {
        if (mustConfirm(d.signatory(), d)) notifications.tell(actor, d.signatory(), d.caseId(), null, Code.DOCUMENT_SIGN);
    }

    /** data: revision, so that nobody confirms a text they have not seen. */
    @Transactional
    public void confirm(UUID userId, UUID draftId, Map<String, Object> data) {
        drafts.open(userId, draftId);
        Draft d = drafts.find(draftId, true).orElseThrow();
        if (!(data.get("revision") instanceof Number n) || n.intValue() != d.revision()) throw DraftService.changed();
        if (!mustConfirm(userId, d)) throw new Problem(HttpStatus.FORBIDDEN, "not_the_signatory", "You are not asked to confirm this document");
        jdbc.update("update docs.drafts set signatory_confirmed_at = now() where draft_id = :id", Map.of("id", draftId));
        audit.record(userId, "confirm_signatory", "document_draft", draftId, d.caseId(), null, Map.of("revision", d.revision()), "Agreed that their name and rank are printed. Not a digital signature.");
    }
}
