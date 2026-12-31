package in.ac.ap.acms.migration;

import in.ac.ap.acms.Problem;
import in.ac.ap.acms.access.AuditLog;
import in.ac.ap.acms.access.CaseAccess;
import in.ac.ap.acms.registration.FieldReader;
import in.ac.ap.acms.registration.InvalidForm;
import in.ac.ap.acms.registration.Numbers;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.sql.Types;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.*;

/**
 * Old cases from a file: upload, match the columns, see what is wrong, import, and undo. Nothing is guessed. A value that is not on a list is a mistake, and its case is left out.
 * Only the administrator who uploaded a file sees its rows, and only until it is imported or discarded. The new cases follow the usual access rules, so an administrator cannot open them.
 */
@Service
class ImportService {
    private static final List<DateTimeFormatter> DATES = java.util.stream.Stream.of("uuuu-MM-dd", "d/M/uuuu", "d-M-uuuu", "d.M.uuuu").map(p -> DateTimeFormatter.ofPattern(p).withResolverStyle(ResolverStyle.STRICT)).toList();
    private static final Map<String, String> RESULTS = Map.of("convicted", "convicted", "conviction", "convicted", "acquitted", "acquitted", "acquittal", "acquitted", "other", "other", "other result", "other");

    /** line: as numbered in the file, where 1 has the headings. */
    record Mistake(int line, String field, String value, String code) {
    }

    /** One case, ready to be written. */
    private record Case(int line, String oldNumber, UUID typeId, String type, UUID unitId, String district, LocalDate registered, String summary, UUID stageId, String stage, LocalDate closed, String priority, UUID officerId, String municipality, String accused, String designation, UUID departmentId, String result) {
    }

    private record Checked(List<Case> cases, List<Mistake> mistakes, int lines) {
    }

    private final NamedParameterJdbcTemplate jdbc;
    private final Numbers numbers;
    private final AuditLog audit;
    private final ObjectMapper json;
    private final Clock clock;

    ImportService(NamedParameterJdbcTemplate jdbc, Numbers numbers, AuditLog audit, ObjectMapper json, Clock clock) {
        this.jdbc = jdbc;
        this.numbers = numbers;
        this.audit = audit;
        this.json = json;
        this.clock = clock;
    }

    // ---------- Reading ----------

    Map<String, Object> page(UUID userId) {
        return Map.of("fields", Arrays.stream(ImportField.values()).map(f -> Map.of("code", f.code(), "required", f.required)).toList(), "imports", jdbc.queryForList("""
                select i.import_id::text id, i.file_name "fileName", i.status, i.rows_read "rowsRead", i.rows_imported "rowsImported", u.display_name "by", i.undo_reason "undoReason", i.created_by = :user mine,
                       to_char(coalesce(i.imported_at, i.created_at) at time zone 'Asia/Kolkata', 'YYYY-MM-DD HH24:MI') "at", to_char(i.undone_at at time zone 'Asia/Kolkata', 'YYYY-MM-DD HH24:MI') "undoneAt",
                       (select count(*)::int from integration.imported_cases x join casework.cases c using (case_id) where x.import_id = i.import_id and c.import_undone_at is null) "stillThere"
                from integration.case_imports i join iam.users u on u.user_id = i.created_by where i.status <> 'discarded' and (i.status <> 'open' or i.created_by = :user) order by i.created_at desc limit 50""", Map.of("user", userId)));
    }

    /** The rows of an open file belong to the person who uploaded it. */
    private Map<String, Object> own(UUID userId, UUID id) {
        List<Map<String, Object>> found = jdbc.queryForList("select import_id, file_name, headings::text headings, lines::text lines, columns::text columns, status from integration.case_imports where import_id = :id and created_by = :user for update", Map.of("id", id, "user", userId));
        if (found.isEmpty()) throw new Problem(HttpStatus.NOT_FOUND, "import_not_found", "This import was not found");
        if (!found.getFirst().get("status").equals("open")) throw new Problem(HttpStatus.CONFLICT, "import_finished", "This file was already imported or discarded");
        return found.getFirst();
    }

    @Transactional
    public Map<String, Object> open(UUID userId, UUID id) {
        return view(own(userId, id));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> view(Map<String, Object> row) {
        List<String> headings = json.readValue((String) row.get("headings"), List.class);
        List<List<String>> lines = json.readValue((String) row.get("lines"), List.class);
        Map<String, Integer> columns = json.readValue((String) row.get("columns"), Map.class);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", row.get("import_id").toString());
        result.put("fileName", row.get("file_name"));
        result.put("headings", headings);
        result.put("examples", lines.stream().limit(3).toList());
        result.put("columns", columns);
        List<String> missing = missing(columns);
        result.put("missing", missing);
        if (missing.isEmpty()) {
            Checked checked = check(lines, columns);
            result.put("rows", checked.lines());
            result.put("ready", checked.cases().size());
            result.put("mistakes", checked.mistakes());
        }
        return result;
    }

    private static List<String> missing(Map<String, Integer> columns) {
        return Arrays.stream(ImportField.values()).filter(f -> f.required && !columns.containsKey(f.code())).map(ImportField::code).toList();
    }

    // ---------- Upload and columns ----------

    @Transactional
    public Map<String, Object> upload(UUID userId, String name, byte[] file) {
        TableFile table = TableFile.read(name, file);
        Map<String, Integer> columns = new LinkedHashMap<>();
        for (ImportField f : ImportField.values()) for (int i = 0; i < table.headings().size(); i++)
            if (!columns.containsKey(f.code()) && !columns.containsValue(i) && f.fits(table.headings().get(i))) columns.put(f.code(), i);
        String shown = Objects.requireNonNullElse(name, "").replaceAll(".*[/\\\\]", "").replaceAll("\\p{Cntrl}", "");
        UUID id = jdbc.queryForObject("insert into integration.case_imports(file_name, headings, lines, columns, rows_read, created_by) values (:name, cast(:headings as jsonb), cast(:lines as jsonb), cast(:columns as jsonb), :rows, :user) returning import_id",
                Map.of("name", shown.length() > 150 ? shown.substring(0, 150) : shown, "headings", json.writeValueAsString(table.headings()), "lines", json.writeValueAsString(table.lines()), "columns", json.writeValueAsString(columns), "rows", table.lines().size(), "user", userId), UUID.class);
        audit.record(userId, "import_upload", "case_import", id, null, null, Map.of("rows", table.lines().size()), "File uploaded");
        return view(own(userId, id));
    }

    @Transactional
    public Map<String, Object> match(UUID userId, UUID id, Map<String, Object> wanted) {
        Map<String, Object> row = own(userId, id);
        int width = json.readValue((String) row.get("headings"), List.class).size();
        Map<String, Integer> columns = new LinkedHashMap<>();
        if (wanted != null) wanted.forEach((code, at) -> {
            if (at == null) return;
            if (Arrays.stream(ImportField.values()).noneMatch(f -> f.code().equals(code)) || !(at instanceof Integer i) || i < 0 || i >= width || columns.containsValue(i))
                throw new Problem(HttpStatus.BAD_REQUEST, "import_columns_wrong", "Each column can be used once");
            columns.put(code, i);
        });
        row.put("columns", json.writeValueAsString(columns));
        jdbc.update("update integration.case_imports set columns = cast(:columns as jsonb) where import_id = :id", Map.of("columns", row.get("columns"), "id", id));
        return view(row);
    }

    @Transactional
    public void discard(UUID userId, UUID id) {
        own(userId, id);
        jdbc.update("update integration.case_imports set status = 'discarded', lines = '[]' where import_id = :id", Map.of("id", id));
        audit.record(userId, "import_discard", "case_import", id, null, null, null, "File discarded");
    }

    // ---------- Checking ----------

    /** Names and codes of a list, in small letters. A name that two entries share is left out, because nobody could say which one is meant. */
    private Map<String, Object> list(String sql) {
        Map<String, Object> found = new HashMap<>();
        Set<String> twice = new HashSet<>();
        jdbc.query(sql, r -> {
            for (int i = 2; i <= r.getMetaData().getColumnCount(); i++) {
                String name = r.getString(i) == null ? "" : same(r.getString(i));
                Object old = found.put(name, r.getObject(1));
                if (old != null && !old.equals(r.getObject(1))) twice.add(name);
            }
        });
        twice.forEach(found::remove);
        found.remove("");
        return found;
    }

    private static String same(String name) {
        return name.strip().replaceAll("[\\s_]+", " ").toLowerCase(Locale.ROOT);
    }

    private static final class Line {
        final int no;
        final List<String> values;
        final Map<String, Integer> columns;
        final List<Mistake> mistakes = new ArrayList<>();

        Line(int no, List<String> values, Map<String, Integer> columns) {
            this.no = no;
            this.values = values;
            this.columns = columns;
        }

        String text(ImportField f, int max) {
            String value = columns.containsKey(f.code()) ? values.get(columns.get(f.code())) : "";
            if (value.isBlank()) {
                if (f.required) wrong(f, "", "required");
                return null;
            }
            if (value.length() > max) wrong(f, value, "too_long");
            return value;
        }

        /** The entry of a list, or null with a mistake. */
        Object from(ImportField f, Map<String, Object> list) {
            String value = text(f, 300);
            if (value == null) return null;
            Object found = list.get(same(value));
            if (found == null) wrong(f, value, "not_on_list");
            return found;
        }

        LocalDate day(ImportField f, LocalDate today) {
            String value = text(f, 100);
            if (value == null) return null;
            for (DateTimeFormatter format : DATES) try {
                LocalDate day = LocalDate.parse(value, format);
                if (day.isAfter(today) || day.getYear() < 1950) wrong(f, value, day.isAfter(today) ? "in_future" : "too_early");
                return day;
            } catch (DateTimeParseException ignored) {
                // the next format
            }
            wrong(f, value, "bad_date");
            return null;
        }

        void wrong(ImportField f, String value, String code) {
            mistakes.add(new Mistake(no, f.code(), value.length() > 80 ? value.substring(0, 79) + "…" : value, code));
        }
    }

    private Checked check(List<List<String>> lines, Map<String, Integer> columns) {
        LocalDate today = LocalDate.now(clock.withZone(FieldReader.INDIA));
        Map<String, Object> types = list("select code, code, name from ref.case_types where is_active"), units = list("select unit_id, unit_name from org.units"), stages = list("select code, code, name from ref.lifecycle_stages where is_active"),
                districts = list("select code, code, label from ref.lookup_values where lookup_type = 'district' and locale = 'en' and is_active"), places = list("select code, code, label from ref.lookup_values where lookup_type = 'municipality' and locale = 'en' and is_active"),
                departments = list("select department_id, name from org.departments where is_active");
        Map<String, UUID> typeIds = new HashMap<>(), stageIds = new HashMap<>();
        jdbc.query("select code, case_type_id from ref.case_types", r -> { typeIds.put(r.getString(1), r.getObject(2, UUID.class)); });
        jdbc.query("select code, stage_id from ref.lifecycle_stages", r -> { stageIds.put(r.getString(1), r.getObject(2, UUID.class)); });
        Set<String> notUsed = new HashSet<>(jdbc.queryForList("select case_type || ' ' || stage_code from workflow.stages_not_used", Map.of(), String.class)),
                imported = new HashSet<>(jdbc.queryForList("select lower(legacy_key) from casework.cases where legacy_source = 'import' and import_undone_at is null", Map.of(), String.class)), seen = new HashSet<>();
        Map<UUID, Map<String, List<UUID>>> officers = new HashMap<>();
        jdbc.query("select o.user_id, o.home_unit_id, o.display_name from " + CaseAccess.REGISTERING_OFFICERS + " o", r -> {
            officers.computeIfAbsent(r.getObject(2, UUID.class), k -> new HashMap<>()).computeIfAbsent(same(r.getString(3)), k -> new ArrayList<>()).add(r.getObject(1, UUID.class));
        });

        List<Case> cases = new ArrayList<>();
        List<Mistake> mistakes = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            Line line = new Line(i + 2, lines.get(i), columns);
            String old = line.text(ImportField.OLD_NUMBER, 100);
            if (old != null && !seen.add(old.toLowerCase(Locale.ROOT))) line.wrong(ImportField.OLD_NUMBER, old, "twice_in_file");
            if (old != null && imported.contains(old.toLowerCase(Locale.ROOT))) line.wrong(ImportField.OLD_NUMBER, old, "already_imported");
            String type = (String) line.from(ImportField.CASE_TYPE, types);
            // An administrator must not see one, not even for the time of an import.
            if ("DISCREET_ENQUIRY".equals(type)) line.wrong(ImportField.CASE_TYPE, line.text(ImportField.CASE_TYPE, 300), "discreet_not_here");
            UUID unit = (UUID) line.from(ImportField.UNIT, units);
            String district = (String) line.from(ImportField.DISTRICT, districts);
            LocalDate registered = line.day(ImportField.REGISTERED_ON, today);
            String summary = line.text(ImportField.SUMMARY, TableFile.MAX_TEXT);
            String stage = (String) line.from(ImportField.STAGE, stages);
            if (stage == null) stage = "CASE_REGISTRATION";
            // Complaint and Receipt need a linked complaint, and the file has none.
            if (type != null && (notUsed.contains(type + " " + stage) || stage.equals("COMPLAINT") || stage.equals("RECEIPT"))) line.wrong(ImportField.STAGE, line.text(ImportField.STAGE, 300), "stage_not_for_type");
            LocalDate closed = line.day(ImportField.CLOSED_ON, today);
            if (closed != null && registered != null && closed.isBefore(registered)) line.wrong(ImportField.CLOSED_ON, closed.toString(), "before_registration");
            if (stage.equals("JUDGEMENT") && closed == null && line.mistakes.stream().noneMatch(m -> m.field().equals(ImportField.CLOSED_ON.code()))) line.wrong(ImportField.CLOSED_ON, "", "judgement_needs_date");
            String priority = line.text(ImportField.PRIORITY, 20);
            if (priority != null && !Set.of("low", "normal", "high", "urgent").contains(same(priority))) line.wrong(ImportField.PRIORITY, priority, "not_on_list");
            UUID officer = null;
            String name = line.text(ImportField.OFFICER, 200);
            if (name != null && unit != null) {
                List<UUID> found = officers.getOrDefault(unit, Map.of()).getOrDefault(same(name), List.of());
                if (found.size() == 1) officer = found.getFirst();
                else line.wrong(ImportField.OFFICER, name, "officer_not_in_unit");
            }
            String place = (String) line.from(ImportField.MUNICIPALITY, places), accused = line.text(ImportField.ACCUSED_NAME, 200), designation = line.text(ImportField.ACCUSED_DESIGNATION, 200);
            UUID department = (UUID) line.from(ImportField.ACCUSED_DEPARTMENT, departments);
            String said = line.text(ImportField.COURT_RESULT, 50), result = said == null ? null : RESULTS.get(same(said));
            if (said != null && result == null) line.wrong(ImportField.COURT_RESULT, said, "not_on_list");
            else if (result != null && !stage.equals("JUDGEMENT")) line.wrong(ImportField.COURT_RESULT, said, "result_needs_judgement");
            if (line.mistakes.isEmpty()) cases.add(new Case(line.no, old, typeIds.get(type), type, unit, district, registered, summary, stageIds.get(stage), stage, closed, priority == null ? "normal" : same(priority), officer, place, accused, designation, department, result));
            else mistakes.addAll(line.mistakes);
        }
        return new Checked(cases, mistakes, lines.size());
    }

    // ---------- Importing ----------

    /** ready: the number of cases the person saw. If something has changed since, nothing is imported. All of it is written, or nothing. */
    @Transactional
    @SuppressWarnings("unchecked")
    public Map<String, Object> run(UUID userId, UUID id, Object ready) {
        Map<String, Object> row = own(userId, id);
        Map<String, Integer> columns = json.readValue((String) row.get("columns"), Map.class);
        if (!missing(columns).isEmpty()) throw new Problem(HttpStatus.CONFLICT, "import_columns_missing", "Choose a column for every required field first");
        Checked checked = check(json.readValue((String) row.get("lines"), List.class), columns);
        if (checked.cases().isEmpty()) throw new Problem(HttpStatus.CONFLICT, "import_nothing", "No case in this file is ready");
        if (!Integer.valueOf(checked.cases().size()).equals(ready)) throw new Problem(HttpStatus.CONFLICT, "import_changed", "The check gave another result now. Look at it again.");
        // One import at a time, so that the numbers of a file follow each other.
        jdbc.queryForList("select pg_advisory_xact_lock(hashtext('case_import'))", Map.of());
        OffsetDateTime now = OffsetDateTime.now(clock);
        int year = LocalDate.now(clock.withZone(FieldReader.INDIA)).getYear();
        for (Case c : checked.cases()) write(userId, id, c, now, year);
        jdbc.update("update integration.case_imports set status = 'imported', lines = '[]', rows_imported = :n, imported_at = clock_timestamp() where import_id = :id", Map.of("n", checked.cases().size(), "id", id));
        audit.record(userId, "import_cases", "case_import", id, null, null, Map.of("read", checked.lines(), "imported", checked.cases().size(), "leftOut", checked.lines() - checked.cases().size()), "Old cases imported");
        return Map.of("read", checked.lines(), "imported", checked.cases().size(), "leftOut", checked.lines() - checked.cases().size());
    }

    private static OffsetDateTime start(LocalDate day) {
        return day == null ? null : day.atStartOfDay(FieldReader.INDIA).toOffsetDateTime();
    }

    private void write(UUID userId, UUID importId, Case c, OffsetDateTime now, int year) {
        String caseNo = numbers.next(Numbers.Series.CASE, year), title = c.summary().replaceAll("\\s+", " ");
        MapSqlParameterSource values = new MapSqlParameterSource("import", importId).addValue("no", caseNo).addValue("type", c.typeId()).addValue("unit", c.unitId()).addValue("department", c.departmentId(), Types.OTHER).addValue("registered", start(c.registered()))
                .addValue("closed", start(c.closed()), Types.TIMESTAMP_WITH_TIMEZONE).addValue("stage", c.stageId()).addValue("priority", c.priority()).addValue("title", title.length() > 120 ? title.substring(0, 119) + "…" : title).addValue("summary", c.summary()).addValue("old", c.oldNumber())
                .addValue("status", c.stage().equals("JUDGEMENT") ? "disposed" : c.closed() != null ? "closed" : switch (c.stage()) {
                    case "INVESTIGATION" -> "investigation";
                    case "CHARGESHEET_FILING" -> "chargesheet_preparation";
                    case "COURT_FILING" -> "court_filing";
                    default -> "registered";
                }).addValue("user", userId).addValue("line", c.line()).addValue("district", c.district()).addValue("officer", c.officerId(), Types.OTHER).addValue("place", c.municipality()).addValue("accused", c.accused()).addValue("designation", c.designation()).addValue("result", c.result()).addValue("now", now);
        UUID caseId = jdbc.queryForObject("""
                insert into casework.cases(case_no, case_type_id, primary_unit_id, department_id, opened_at, registered_at, closed_at, current_stage_id, status, priority, title, summary, legacy_source, legacy_key, case_attributes, created_by, updated_by)
                values (:no, :type, :unit, :department, :registered, :registered, :closed, :stage, :status, :priority, :title, :summary, 'import', :old, '{"source": "Imported from the old system"}', :user, :user) returning case_id""", values, UUID.class);
        values.addValue("case", caseId);
        jdbc.update("insert into casework.case_registrations(case_id, source, district) values (:case, 'OLD_SYSTEM', :district)", values);
        // The file does not say when the present stage began, so an open case is in it since today. It gets no due date by itself.
        jdbc.update("insert into workflow.case_stages(case_id, stage_id, status, started_at, completed_at, owner_user_id, owner_unit_id, notes) values (:case, :stage, " + (c.closed() == null ? "'in_progress', :now, null" : "'completed', :closed, :closed") + ", :officer, :unit, 'Imported from the old system')", values);
        if (c.officerId() != null) jdbc.update("insert into casework.case_assignments(case_id, user_id, assignment_role, assigned_unit_id, assigned_by, reason, is_suggestion) values (:case, :officer, 'investigating_officer', :unit, :user, 'From the old system', true)", values);
        if (c.accused() != null) jdbc.update("insert into casework.case_parties(case_id, party_type, role_in_case, person_name, designation, department_id, created_by) values (:case, 'public_servant', 'accused', :accused, :designation, :department, :user)", values);
        if (c.municipality() != null) jdbc.update("insert into casework.case_municipalities(case_id, municipality, recorded_by) values (:case, :place, :user)", values);
        if (c.result() != null) jdbc.update("insert into casework.court_results(case_id, result, note, recorded_by) values (:case, :result, 'From the old system', :user)", values);
        jdbc.update("insert into workflow.events(case_id, event_type, to_status, actor_id, reason, details) values (:case, 'case_imported', :old, :user, 'Imported from the old system', jsonb_build_object('case_no', cast(:no as text)))", values);
        jdbc.update("insert into integration.imported_cases(import_id, case_id, line_no) values (:import, :case, :line)", values);
        audit.record(userId, "import", "case", caseId, caseId, null, Map.of("caseNo", caseNo, "oldNumber", c.oldNumber()), "Imported from the old system");
    }

    // ---------- Undoing ----------

    /** Cases that nobody has worked on since are set aside: nobody can open them, and no figure counts them. The others stay. Nothing is deleted. */
    @Transactional
    public Map<String, Object> undo(UUID userId, UUID id, Map<String, Object> data) {
        List<String> status = jdbc.queryForList("select status from integration.case_imports where import_id = :id and status <> 'discarded' for update", Map.of("id", id), String.class);
        if (status.isEmpty()) throw new Problem(HttpStatus.NOT_FOUND, "import_not_found", "This import was not found");
        if (!status.getFirst().equals("imported")) throw new Problem(HttpStatus.CONFLICT, "import_not_undoable", "Only a finished import can be undone, and only once");
        FieldReader form = new FieldReader(clock);
        String reason = form.text("reason", data == null ? null : data.get("reason"), true, 1000);
        if (!form.errors.isEmpty()) throw InvalidForm.wrong(form.errors);
        // Opening a case is not work on it. What the system does by itself has no user.
        List<UUID> untouched = jdbc.queryForList("""
                select x.case_id from integration.imported_cases x join casework.cases c using (case_id) join integration.case_imports i using (import_id)
                where x.import_id = :id and c.import_undone_at is null and not exists (select 1 from audit.events e where e.case_id = x.case_id and e.actor_user_id is not null and e.action not in ('view', 'import') and e.occurred_at >= i.imported_at)
                for update of c""", Map.of("id", id), UUID.class);
        int all = Objects.requireNonNull(jdbc.queryForObject("select count(*)::int from integration.imported_cases where import_id = :id", Map.of("id", id), Integer.class));
        for (UUID caseId : untouched) {
            MapSqlParameterSource values = new MapSqlParameterSource("id", caseId).addValue("user", userId).addValue("import", id.toString());
            // The old number is free again: the database allows each number once for each source.
            jdbc.update("update casework.cases set import_undone_at = now(), legacy_source = 'undone import ' || :import, status = 'closed', closed_at = coalesce(closed_at, now()), updated_at = clock_timestamp(), updated_by = :user where case_id = :id", values);
            jdbc.update("update workflow.case_stages set status = 'completed', completed_at = now() where case_id = :id and status = 'in_progress'", values);
            jdbc.update("update casework.case_assignments set effective_to = now(), status = 'ended' where case_id = :id and effective_to is null and status = 'active'", values);
            audit.record(userId, "import_undone", "case", caseId, caseId, null, null, reason);
        }
        jdbc.update("update integration.case_imports set status = 'undone', undone_at = now(), undone_by = :user, undo_reason = :reason where import_id = :id", Map.of("user", userId, "reason", reason, "id", id));
        audit.record(userId, "import_undo", "case_import", id, null, null, Map.of("setAside", untouched.size(), "kept", all - untouched.size()), reason);
        return Map.of("setAside", untouched.size(), "kept", all - untouched.size());
    }

    // ---------- A file to try it with ----------

    byte[] sample() {
        List<String> units = jdbc.queryForList("select distinct o.unit_name from " + CaseAccess.REGISTERING_OFFICERS + " r join org.units o on o.unit_id = r.home_unit_id order by 1 limit 2", Map.of(), String.class);
        String a = units.getFirst(), b = units.getLast();
        return TableFile.sample(List.of(
                List.of("Crime No", "Type of case", "Range", "District", "Date of registration", "Brief facts", "Present stage", "Date of closure", "Accused name", "Designation", "Municipality", "Result"),
                List.of("OLD/2019/001", "Trap", a, "Guntur", "12/03/2019", "Fictional sample: a clerk asked for money to pass a bill.", "Judgement", "20/08/2022", "Fictional Officer Uma", "Junior Assistant", "Guntur", "Convicted"),
                List.of("OLD/2019/002", "Trap", a, "Vijayawada", "04/07/2019", "Fictional sample: money was asked for a water connection.", "Judgement", "11/01/2023", "Fictional Officer Vani", "Assistant Engineer", "Vijayawada", "Acquitted"),
                List.of("OLD/2020/003", "Disproportionate Assets", b, "Nellore", "18/02/2020", "Fictional sample: assets above the known income.", "Court Filing", "", "Fictional Officer Teja", "Tahsildar", "Nellore", ""),
                List.of("OLD/2020/004", "Surprise Check", b, "Tirupati", "09/09/2020", "Fictional sample: cash that was not accounted for was found in an office.", "Investigation", "30/11/2020", "", "", "Tirupati", ""),
                List.of("OLD/2021/005", "Criminal Misconduct", a, "Eluru", "25/05/2021", "Fictional sample: stock entries did not match the store.", "Investigation", "", "Fictional Officer Sita", "Store Keeper", "Eluru", ""),
                List.of("OLD/2021/006", "Trap", a, "Guntur", "2021-10-01", "Fictional sample: a date in another form is read too.", "Chargesheet Filing", "", "Fictional Officer Ravi", "Village Revenue Officer", "Guntur", ""),
                List.of("OLD/2021/006", "Trap", a, "Guntur", "02/10/2021", "Fictional sample with a mistake: the old number is there twice.", "", "", "", "", "", ""),
                List.of("OLD/2022/007", "Trap", a, "Atlantis", "14/04/2022", "Fictional sample with a mistake: this district does not exist.", "", "", "", "", "", ""),
                List.of("OLD/2022/008", "Regular Enquiry", b, "Kadapa", "31/02/2022", "Fictional sample with a mistake: 31 February does not exist.", "", "", "", "", "", ""),
                List.of("OLD/2022/009", "Trap", b, "Kurnool", "05/06/2022", "Fictional sample with a mistake: the closing date is before the registration.", "Investigation", "01/06/2022", "", "", "", "")));
    }
}
