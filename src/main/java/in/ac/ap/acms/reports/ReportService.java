package in.ac.ap.acms.reports;

import in.ac.ap.acms.reports.ReportSpec.Kind;
import in.ac.ap.acms.stats.Figure;
import in.ac.ap.acms.stats.Figure.Group;
import in.ac.ap.acms.stats.Figure.Measure;
import in.ac.ap.acms.stats.StatsService;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.*;

/** Makes a report. Every number comes from StatsService, so it is the same as on the dashboard, and the cases behind it come from the same query. */
@Service
class ReportService {
    static final int SHOWN = 500, IN_FILE = 5000;

    /** A column of numbers. days: the average days, and not the number of cases. result: convicted, acquitted, other, or rate for the conviction rate. figure is what the page asks for again to list the cases. */
    record Head(Measure measure, boolean days, String result, Figure figure) {
    }

    /** cells are in the order of the heads. A null is a number that does not exist, such as the average of no stage. */
    record Line(String key, String name, List<Number> cells) {
    }

    record Section(Group group, List<Head> heads, List<Line> rows) {
    }

    /** cases is null if the report has no list. count is the number of all cases on the list, which may be longer than what is shown. */
    record Report(ReportSpec spec, LocalDate from, LocalDate to, LocalDate today, List<Section> sections, List<Map<String, Object>> cases, Integer count) {
    }

    private final StatsService stats;

    ReportService(StatsService stats) {
        this.stats = stats;
    }

    Report make(UUID userId, ReportSpec spec, int limit) {
        List<Measure> state = List.of(Measure.PENDING, Measure.OVERDUE), all = List.of(Measure.REGISTERED, Measure.DISPOSED, Measure.PENDING, Measure.OVERDUE);
        List<Section> sections = switch (spec.kind()) {
            case SUMMARY -> List.of(section(userId, spec, Group.NONE, all), section(userId, spec, Group.CASE_TYPE, all), section(userId, spec, Group.UNIT, all), section(userId, spec, Group.STAGE, state));
            case PENDING -> List.of(section(userId, spec, Group.STAGE, state), section(userId, spec, Group.UNIT, state));
            case OVERDUE -> List.of(section(userId, spec, Group.UNIT, List.of(Measure.OVERDUE)), section(userId, spec, Group.OFFICER, List.of(Measure.OVERDUE)));
            case OFFICERS -> List.of(section(userId, spec, Group.OFFICER, List.of(Measure.PENDING, Measure.OVERDUE, Measure.REGISTERED, Measure.DISPOSED)));
            case STAGES -> List.of(section(userId, spec, Group.STAGE, List.of(Measure.STAGE_DAYS)), section(userId, spec, Group.CASE_TYPE, List.of(Measure.STAGE_DAYS)), section(userId, spec, Group.UNIT, List.of(Measure.STAGE_DAYS)));
            case CONVICTIONS -> List.of(convictions(userId, spec, Group.NONE), convictions(userId, spec, Group.CASE_TYPE), convictions(userId, spec, Group.UNIT), convictions(userId, spec, Group.YEAR));
            case MUNICIPALITIES -> List.of(section(userId, spec, Group.MUNICIPALITY, all), section(userId, spec, Group.DISTRICT, all));
            case LIST -> List.of();
        };
        LocalDate today = stats.today();
        LocalDate[] days = spec.days(today);
        Figure listed = spec.cases() == null ? null : spec.figure(spec.cases(), Group.NONE);
        return new Report(spec, days[0], days[1], today, sections, listed == null ? null : stats.listed(userId, listed, limit), listed == null ? null : stats.count(userId, listed).cases());
    }

    /**
     * Judgements by result. The rate is the convicted cases out of the convicted and the acquitted ones. Other results and cases without a recorded result do not count in it.
     * Officers are not compared: what a court decides is not a measure of an officer.
     */
    private Section convictions(UUID userId, ReportSpec spec, Group group) {
        List<Figure> figures = List.of(spec.figure(Measure.JUDGED, group), spec.judged("convicted", group), spec.judged("acquitted", group), spec.judged("other", group));
        Map<String, String> names = new LinkedHashMap<>();
        Map<String, Integer[]> counts = new HashMap<>();
        for (int i = 0; i < figures.size(); i++) {
            StatsService.Result result = stats.count(userId, figures.get(i));
            for (StatsService.Row row : group == Group.NONE ? List.of(new StatsService.Row("all", null, result.cases(), null, null)) : result.rows()) {
                String key = row.key() == null ? "none" : row.key();
                names.putIfAbsent(key, row.key() == null ? "Not recorded" : row.name());
                counts.computeIfAbsent(key, k -> new Integer[]{0, 0, 0, 0})[i] = row.cases();
            }
        }
        List<Head> heads = new ArrayList<>(List.of(new Head(Measure.JUDGED, false, null, figures.get(0))));
        List<String> results = List.of("convicted", "acquitted", "other");
        for (int i = 0; i < 3; i++) heads.add(new Head(Measure.JUDGED, false, results.get(i), figures.get(i + 1)));
        heads.add(new Head(Measure.JUDGED, false, "rate", null));
        return new Section(group, heads, names.entrySet().stream().map(e -> {
            Integer[] n = counts.get(e.getKey());
            return new Line(e.getKey(), e.getValue(), Arrays.asList(n[0], n[1], n[2], n[3], n[1] + n[2] == 0 ? null : Math.round(n[1] * 100f / (n[1] + n[2]))));
        }).toList());
    }

    /** One table: a row for each value of the group, and a column for each measure. */
    private Section section(UUID userId, ReportSpec spec, Group group, List<Measure> measures) {
        List<Head> heads = new ArrayList<>();
        Map<String, String> names = new LinkedHashMap<>();
        Map<String, List<Number>> cells = new HashMap<>();
        for (Measure measure : measures) {
            Figure figure = spec.figure(measure, group);
            StatsService.Result result = stats.count(userId, figure);
            List<StatsService.Row> rows = group == Group.NONE ? List.of(new StatsService.Row("all", null, result.cases(), result.days(), null)) : result.rows();
            boolean isDays = measure == Measure.STAGE_DAYS;
            int at = heads.size(), width = isDays ? 2 : 1;
            heads.add(new Head(measure, false, null, figure));
            if (isDays) heads.add(new Head(measure, true, null, figure));
            for (StatsService.Row row : rows) {
                String key = row.key() == null ? "none" : row.key();
                names.putIfAbsent(key, row.key() == null ? "Not recorded" : row.name());
                List<Number> line = cells.computeIfAbsent(key, k -> new ArrayList<>());
                while (line.size() < at) line.add(0);
                line.add(row.cases());
                if (isDays) line.add(row.days());
            }
            cells.values().forEach(line -> {
                while (line.size() < at + width) line.add(0);
            });
        }
        return new Section(group, heads, names.entrySet().stream().map(e -> new Line(e.getKey(), e.getValue(), cells.get(e.getKey()))).toList());
    }

    /** The filters in words, for a file. The names come from the lists of this person, so nothing else is named. */
    List<String> filters(UUID userId, ReportSpec spec) {
        Map<String, Object> options = stats.options(userId);
        List<String> words = new ArrayList<>();
        add(words, "Case type", options.get("caseTypes"), spec.caseType());
        add(words, "Range or unit", options.get("units"), Objects.toString(spec.unitId(), null));
        add(words, "District", options.get("districts"), spec.district());
        add(words, "Stage", options.get("stages"), spec.stage());
        add(words, "Investigating Officer", options.get("officers"), Objects.toString(spec.officerId(), null));
        return words;
    }

    private static void add(List<String> words, String label, Object list, String code) {
        if (code == null) return;
        String name = "not in your lists";
        for (Object item : (List<?>) list) if (item instanceof Map<?, ?> m && code.equals(Objects.toString(m.get("code"), null))) name = Objects.toString(m.get("name"));
        words.add(label + ": " + name);
    }

    static String title(Kind kind) {
        return switch (kind) {
            case SUMMARY -> "Case summary";
            case PENDING -> "Pending cases";
            case OVERDUE -> "Overdue cases";
            case OFFICERS -> "Officer workload";
            case STAGES -> "Average time per stage";
            case CONVICTIONS -> "Convictions";
            case MUNICIPALITIES -> "Municipality hotspots";
            case LIST -> "List of cases";
        };
    }

    static String title(Group group) {
        return switch (group) {
            case CASE_TYPE -> "Case type";
            case UNIT -> "Range or unit";
            case STAGE -> "Stage";
            case OFFICER -> "Investigating Officer";
            case MUNICIPALITY -> "Municipality";
            case DISTRICT -> "District";
            case YEAR -> "Year";
            default -> "All cases";
        };
    }

    static String title(Head head) {
        if (head.result() != null) return switch (head.result()) {
            case "convicted" -> "Convicted";
            case "acquitted" -> "Acquitted";
            case "rate" -> "Conviction rate, %";
            default -> "Other result";
        };
        return switch (head.measure()) {
            case JUDGED -> "Reached judgement in the period";
            case REGISTERED -> "Registered in the period";
            case DISPOSED -> "Disposed in the period";
            case PENDING -> "Pending today";
            case OVERDUE -> "Overdue today";
            default -> head.days() ? "Average days in a stage" : "Cases";
        };
    }

}
