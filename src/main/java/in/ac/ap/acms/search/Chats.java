package in.ac.ap.acms.search;

import in.ac.ap.acms.Problem;
import in.ac.ap.acms.access.AuditLog;
import in.ac.ap.acms.access.CaseAccess;
import in.ac.ap.acms.access.CaseVersion;
import in.ac.ap.acms.registration.InvalidForm;
import in.ac.ap.acms.search.FollowUp.Case;
import in.ac.ap.acms.search.FollowUp.Earlier;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.sql.Types;
import java.util.*;
import java.util.stream.Collectors;

/**
 * The chats of the AI search. Only their owner can read them. Whether that person may still open each case is checked again at every reading, and what could reveal
 * a case that they may not open any more is left out: the question, the answer and the title of the chat.
 */
@Service
public class Chats {
    private static final int TITLE = 80, MOST_LISTED = 300;
    /** Only chats of this user that are not too old. A chat that is due for deletion is already gone for its owner. */
    private static final String MINE = " c.user_id = :userId and c.last_used_at > now() - make_interval(days => (select value from workflow.pattern_limits where code = 'chat_days')) ";
    private static final String HIDDEN = "exists (select 1 from ai.chat_turn_cases x where x.turn_id = t.turn_id and x.case_id not in (select case_id from visible_cases))";
    /** One hidden question hides the title, because the title is a question or was written by the user. */
    private static final String TITLE_HIDDEN = "(exists (select 1 from ai.chat_turns t where t.chat_id = c.chat_id and " + HIDDEN + ") or (c.case_id is not null and c.case_id not in (select case_id from visible_cases)))";

    public record Listed(UUID id, String title, boolean hidden, String lastUsed) {
    }

    /** events: the lines that the browser got, so it draws an old answer as it drew the new one. changed: the case has changed since. */
    public record Turn(UUID id, String question, String understood, String askedAt, boolean hidden, boolean changed, String outcome, Map<String, Object> scope, List<Map<String, Object>> events) {
    }

    public record Chat(UUID id, String title, boolean hidden, UUID caseId, String caseNo, List<Turn> turns) {
    }

    /** A question that is being answered. */
    record Started(UUID chatId, UUID turnId, String title, String askedAt) {
    }

    private final NamedParameterJdbcTemplate jdbc;
    private final CaseVersion versions;
    private final AuditLog audit;
    private final ObjectMapper json;

    Chats(NamedParameterJdbcTemplate jdbc, CaseVersion versions, AuditLog audit, ObjectMapper json) {
        this.jdbc = jdbc;
        this.versions = versions;
        this.audit = audit;
        this.json = json;
    }

    // ---------- Reading ----------

    public List<Listed> list(UUID userId) {
        return jdbc.query(CaseAccess.WITH_VISIBLE_CASES + "select c.*, " + TITLE_HIDDEN + " hidden, to_char(c.last_used_at at time zone 'Asia/Kolkata', 'YYYY-MM-DD HH24:MI') used from ai.chats c where" + MINE + "order by c.last_used_at desc limit " + MOST_LISTED,
                Map.of("userId", userId), (r, i) -> new Listed(r.getObject("chat_id", UUID.class), r.getBoolean("hidden") ? null : r.getString("title"), r.getBoolean("hidden"), r.getString("used")));
    }

    @SuppressWarnings("unchecked")
    public Chat read(UUID userId, UUID chatId) {
        Map<String, Object> values = Map.of("userId", userId, "id", chatId);
        Map<String, Object> chat = jdbc.queryForList(CaseAccess.WITH_VISIBLE_CASES + "select c.title, " + TITLE_HIDDEN + " hidden, v.case_id, k.case_no from ai.chats c left join visible_cases v on v.case_id = c.case_id left join casework.cases k on k.case_id = v.case_id where c.chat_id = :id and" + MINE, values)
                .stream().findFirst().orElseThrow(Chats::missing);
        Map<UUID, Set<UUID>> changed = changed(userId, chatId);
        List<Turn> turns = jdbc.query(CaseAccess.WITH_VISIBLE_CASES + "select t.*, " + HIDDEN + " hidden, to_char(t.asked_at at time zone 'Asia/Kolkata', 'YYYY-MM-DD HH24:MI') asked_time from ai.chat_turns t where t.chat_id = :id order by t.place", values, (r, i) -> {
            UUID id = r.getObject("turn_id", UUID.class);
            // No outcome either: "answered" would say something about a hidden case.
            if (r.getBoolean("hidden")) return new Turn(id, null, null, r.getString("asked_time"), true, false, "hidden", Map.of(), List.of());
            String question = r.getString("question"), asked = r.getString("asked");
            return new Turn(id, question, asked.equals(question) ? null : asked, r.getString("asked_time"), false, changed.containsKey(id), r.getString("outcome"), json.readValue(r.getString("scope"), Map.class), json.readValue(r.getString("events"), List.class));
        });
        boolean hidden = (Boolean) chat.get("hidden");
        return new Chat(chatId, hidden ? null : (String) chat.get("title"), hidden, (UUID) chat.get("case_id"), (String) chat.get("case_no"), turns);
    }

    /** The questions whose case is not as it was when they were answered. */
    private Map<UUID, Set<UUID>> changed(UUID userId, UUID chatId) {
        Map<UUID, String> now = new HashMap<>();
        Map<UUID, Set<UUID>> changed = new HashMap<>();
        jdbc.query(CaseAccess.WITH_VISIBLE_CASES + "select x.turn_id, x.case_id, x.version from ai.chat_turn_cases x join ai.chat_turns t using (turn_id) join visible_cases using (case_id) where t.chat_id = :id and x.version is not null", Map.of("userId", userId, "id", chatId), r -> {
            UUID caseId = r.getObject("case_id", UUID.class);
            if (!now.computeIfAbsent(caseId, id -> versions.of(id).version()).equals(r.getString("version"))) changed.computeIfAbsent(r.getObject("turn_id", UUID.class), t -> new HashSet<>()).add(caseId);
        });
        return changed;
    }

    private static Problem missing() {
        return new Problem(HttpStatus.NOT_FOUND, "chat_not_found", "Chat not found");
    }

    // ---------- What the chat remembers ----------

    /** Those of these cases that the user can open, by number. The others are not told apart from cases that do not exist. */
    Map<String, Case> visible(UUID userId, Collection<String> numbers) {
        if (numbers.isEmpty()) return Map.of();
        return jdbc.query(CaseAccess.WITH_VISIBLE_CASES + "select c.case_id, c.case_no from casework.cases c join visible_cases using (case_id) where upper(c.case_no) in (:numbers)", Map.of("userId", userId, "numbers", numbers), Chats::aCase)
                .stream().collect(Collectors.toMap(c -> c.no().toUpperCase(Locale.ROOT), c -> c));
    }

    Optional<Case> visible(UUID userId, UUID caseId) {
        return caseId == null ? Optional.empty() : jdbc.query(CaseAccess.WITH_VISIBLE_CASES + "select c.case_id, c.case_no from casework.cases c join visible_cases using (case_id) where c.case_id = :id", Map.of("userId", userId, "id", caseId), Chats::aCase).stream().findFirst();
    }

    private static Case aCase(java.sql.ResultSet r, int row) throws java.sql.SQLException {
        return new Case(r.getObject("case_id", UUID.class), r.getString("case_no"));
    }

    /** Only questions, never answers. A question that is hidden from the user now is not used. */
    Earlier earlier(UUID userId, UUID chatId) {
        if (chatId == null) return Earlier.NONE;
        Map<String, Object> values = Map.of("userId", userId, "id", chatId);
        if (jdbc.queryForList("select 1 from ai.chats c where c.chat_id = :id and" + MINE, values).isEmpty()) throw missing();
        List<Case> known = jdbc.query(CaseAccess.WITH_VISIBLE_CASES + "select c.case_id, c.case_no from ai.chat_turn_cases x join ai.chat_turns t using (turn_id) join visible_cases using (case_id) join casework.cases c using (case_id) where t.chat_id = :id and x.named group by c.case_id, c.case_no order by max(t.place) desc, c.case_no", values, Chats::aCase);
        return jdbc.query(CaseAccess.WITH_VISIBLE_CASES + "select t.asked, " + HIDDEN + " hidden, case when jsonb_array_length(coalesce(t.events #> '{0,record,lines}', '[]')) = 1 then t.events #>> '{0,record,lines,0,field}' end field from ai.chat_turns t where t.chat_id = :id and t.outcome <> 'which_case' order by t.place desc limit 1", values, (r, i) -> {
            String field = r.getString("field");
            return r.getBoolean("hidden") ? new Earlier(null, null, known) : new Earlier(r.getString("asked"), field != null && Set.of("accused", "officer", "supervisor", "complainant").contains(field) ? field : null, known);
        }).stream().findFirst().orElse(new Earlier(null, null, known));
    }

    // ---------- Writing ----------

    /** Before the search, so that a question is kept also when the user stops it. replaces: a question that only asked "Which case?". */
    @Transactional
    public Started start(UUID userId, UUID chatId, UUID replaces, String question, String asked, Case topic, Map<String, Object> scope, Collection<Case> named) {
        UUID id = chatId;
        if (id == null) {
            String title = question.length() <= TITLE ? question : question.substring(0, question.offsetByCodePoints(0, Math.min(TITLE, question.codePointCount(0, question.length())))).strip() + "…";
            id = jdbc.queryForObject("insert into ai.chats(user_id, title) values (:userId, :title) returning chat_id", Map.of("userId", userId, "title", title), UUID.class);
        } else if (jdbc.queryForList("select 1 from ai.chats c where c.chat_id = :id and" + MINE + "for update", Map.of("userId", userId, "id", id)).isEmpty()) throw missing();
        if (replaces != null) jdbc.update("delete from ai.chat_turns where turn_id = :turn and chat_id = :id and outcome = 'which_case'", Map.of("turn", replaces, "id", id));
        jdbc.update("update ai.chats set last_used_at = now(), case_id = :caseId where chat_id = :id", new MapSqlParameterSource("id", id).addValue("caseId", topic == null ? null : topic.id(), Types.OTHER));
        Map<String, Object> turn = jdbc.queryForMap("insert into ai.chat_turns(chat_id, place, question, asked, scope) select :id, coalesce(max(place), 0) + 1, :question, :asked, cast(:scope as jsonb) from ai.chat_turns where chat_id = :id returning turn_id, to_char(asked_at at time zone 'Asia/Kolkata', 'YYYY-MM-DD HH24:MI') asked_at",
                Map.of("id", id, "question", question, "asked", asked, "scope", json.writeValueAsString(scope)));
        UUID turnId = (UUID) turn.get("turn_id");
        for (Case c : new LinkedHashSet<>(named)) link(turnId, c.id(), true, null);
        return new Started(id, turnId, jdbc.queryForObject("select title from ai.chats where chat_id = :id", Map.of("id", id), String.class), (String) turn.get("asked_at"));
    }

    /**
     * all: every case in the answer. restsOn: the cases that the answer was made from, with their version at the time of the search.
     * If the user has deleted the chat meanwhile, nothing is kept.
     */
    @Transactional
    public void finish(Started turn, String outcome, List<Map<String, Object>> events, Collection<UUID> all, Map<UUID, String> restsOn, Case topic) {
        if (jdbc.update("update ai.chat_turns set outcome = :outcome, events = cast(:events as jsonb) where turn_id = :id", Map.of("id", turn.turnId(), "outcome", outcome, "events", json.writeValueAsString(events))) == 0) return;
        for (UUID c : new LinkedHashSet<>(all)) if (!restsOn.containsKey(c)) link(turn.turnId(), c, false, null);
        // Without an answer these are only cases that came back in the search.
        boolean talkedAbout = Set.of("answered", "record", "summary").contains(outcome);
        restsOn.forEach((c, version) -> link(turn.turnId(), c, talkedAbout, version));
        if (topic != null) jdbc.update("update ai.chats set case_id = :caseId where chat_id = :id", Map.of("id", turn.chatId(), "caseId", topic.id()));
    }

    private void link(UUID turnId, UUID caseId, boolean named, String version) {
        jdbc.update("insert into ai.chat_turn_cases(turn_id, case_id, named, version) values (:turn, :case, :named, :version) on conflict (turn_id, case_id) do update set named = chat_turn_cases.named or excluded.named, version = coalesce(excluded.version, chat_turn_cases.version)",
                new MapSqlParameterSource("turn", turnId).addValue("case", caseId).addValue("named", named).addValue("version", version, Types.VARCHAR));
    }

    String version(UUID caseId) {
        return versions.of(caseId).version();
    }

    /** A hidden title stays hidden, so it cannot be replaced either. */
    public void rename(UUID userId, UUID chatId, String title) {
        String name = title == null ? "" : title.replace("\u0000", "").replaceAll("\\s+", " ").strip();
        if (name.isEmpty() || name.codePointCount(0, name.length()) > TITLE) throw new Problem(HttpStatus.BAD_REQUEST, "chat_title", "Give the chat a name of at most 80 characters");
        if (read(userId, chatId).hidden()) throw missing();
        jdbc.update("update ai.chats c set title = :title where c.chat_id = :id and c.user_id = :userId", Map.of("title", name, "id", chatId, "userId", userId));
    }

    public void delete(UUID userId, UUID chatId) {
        if (jdbc.update("delete from ai.chats c where c.chat_id = :id and c.user_id = :userId", Map.of("id", chatId, "userId", userId)) == 0) throw missing();
    }

    // ---------- How long chats are kept ----------

    /** DEMO ASSUMPTION: 90 days after the last question. ACB has not confirmed it, and the administrator can change it. */
    public int days() {
        return Objects.requireNonNull(jdbc.queryForObject("select value from workflow.pattern_limits where code = 'chat_days'", Map.of(), Integer.class));
    }

    @Transactional
    public int changeDays(UUID actor, Object value) {
        String text = String.valueOf(value).strip();
        int days = text.matches("\\d{1,3}") ? Integer.parseInt(text) : 0, before = days();
        if (days < 1 || days > 365) throw InvalidForm.wrong(Map.of("days", "chat_days"));
        jdbc.update("update workflow.pattern_limits set value = :value where code = 'chat_days'", Map.of("value", days));
        audit.record(actor, "update", "time_limit", null, null, Map.of("chat_days", before), Map.of("chat_days", days), "Days that AI search chats are kept changed");
        return days;
    }

    /** Called every hour. */
    public int deleteOld() {
        return jdbc.update("delete from ai.chats c where c.last_used_at <= now() - make_interval(days => :days)", Map.of("days", days()));
    }
}
