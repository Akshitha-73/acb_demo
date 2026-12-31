package in.ac.ap.acms.drafting;

import in.ac.ap.acms.Problem;
import org.springframework.http.HttpStatus;

import java.util.*;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The text of a draft, as a list of blocks. Only these shapes are ever stored, so nothing the browser sends can become HTML or a script.
 * <pre>
 * {id, type: "title" | "heading" | "paragraph", key?, runs: [run]}
 * {id, type: "list", items: [[run]]}
 * {id, type: "table", rows: [[[run]]]}      rows, cells, runs
 * run: {t: text, b?: true, ai?: the ID of the AI sentence it belongs to}
 * </pre>
 * key marks the paragraph of a section that the AI can write.
 */
final class Blocks {
    static final Pattern UNFINISHED = Pattern.compile("\\[\\s*To be completed\\b[^\\]\\n]{0,300}]?", Pattern.CASE_INSENSITIVE);
    private static final int MOST_BLOCKS = 500, MOST_TEXT = 200_000;
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_-]{1,40}");

    private Blocks() {
    }

    // ---------- Building ----------

    static Map<String, Object> run(String text) {
        return new LinkedHashMap<>(Map.of("t", text));
    }

    static Map<String, Object> text(String type, String text) {
        return block(type, "runs", List.of(run(text)));
    }

    static Map<String, Object> section(String key, String text) {
        Map<String, Object> block = text("paragraph", text);
        block.put("key", key);
        return block;
    }

    static Map<String, Object> list(List<String> items) {
        return block("list", "items", items.stream().map(i -> List.of(run(i))).toList());
    }

    /** The first row is the heading row. */
    static Map<String, Object> table(List<List<String>> rows) {
        List<Object> all = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            boolean bold = i == 0;
            all.add(rows.get(i).stream().map(cell -> {
                Map<String, Object> run = run(cell);
                if (bold) run.put("b", true);
                return List.of(run);
            }).toList());
        }
        return block("table", "rows", all);
    }

    private static Map<String, Object> block(String type, String part, Object content) {
        Map<String, Object> block = new LinkedHashMap<>();
        block.put("id", "b" + UUID.randomUUID().toString().substring(0, 13));
        block.put("type", type);
        block.put(part, content);
        return block;
    }

    static String toBeCompleted(String what) {
        return "[To be completed: " + what + "]";
    }

    // ---------- Reading what the browser sent ----------

    /** aiSentence gives the text of an AI sentence of this draft. A changed sentence is the user's own text, so it loses its mark. */
    static List<Map<String, Object>> clean(Object sent, Function<String, String> aiSentence) {
        if (!(sent instanceof List<?> list) || list.size() > MOST_BLOCKS) throw wrong();
        List<Map<String, Object>> result = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        int length = 0;
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> from)) throw wrong();
            Map<String, Object> to = new LinkedHashMap<>();
            String id = String.valueOf(from.get("id")), type = String.valueOf(from.get("type"));
            if (!ID.matcher(id).matches() || !ids.add(id)) throw wrong();
            to.put("id", id);
            to.put("type", type);
            if (from.get("key") instanceof String key && ID.matcher(key).matches()) to.put("key", key);
            switch (type) {
                case "title", "heading", "paragraph" -> to.put("runs", runs(from.get("runs"), aiSentence));
                case "list" -> to.put("items", listOf(from.get("items"), 200).stream().map(i -> runs(i, aiSentence)).toList());
                case "table" -> to.put("rows", listOf(from.get("rows"), 300).stream().map(row -> listOf(row, 12).stream().map(cell -> runs(cell, aiSentence)).toList()).toList());
                default -> throw wrong();
            }
            length += plain(to).length();
            result.add(to);
        }
        if (length > MOST_TEXT) throw new Problem(HttpStatus.CONTENT_TOO_LARGE, "draft_too_long", "The document is too long");
        return result;
    }

    private static List<?> listOf(Object value, int most) {
        if (!(value instanceof List<?> list) || list.size() > most) throw wrong();
        return list;
    }

    private static List<Map<String, Object>> runs(Object sent, Function<String, String> aiSentence) {
        List<Map<String, Object>> runs = new ArrayList<>();
        for (Object item : listOf(sent, 2000)) {
            if (!(item instanceof Map<?, ?> from) || !(from.get("t") instanceof String text)) throw wrong();
            Map<String, Object> run = run(text.replace("\u00a0", " ").replaceAll("[\\p{Cntrl}&&[^\\n]]", ""));
            if (Boolean.TRUE.equals(from.get("b"))) run.put("b", true);
            if (from.get("ai") instanceof String ai) run.put("ai", ai);
            if (!run.get("t").equals("")) runs.add(run);
        }
        // Bold cuts a sentence into several runs, so the runs of one sentence are compared together.
        for (int i = 0; i < runs.size(); ) {
            Object ai = runs.get(i).get("ai");
            int end = i + 1;
            StringBuilder text = new StringBuilder((String) runs.get(i).get("t"));
            while (ai != null && end < runs.size() && ai.equals(runs.get(end).get("ai"))) text.append(runs.get(end++).get("t"));
            if (ai != null && !text.toString().strip().equals(aiSentence.apply((String) ai))) runs.subList(i, end).forEach(r -> r.remove("ai"));
            i = end;
        }
        return runs;
    }

    private static Problem wrong() {
        return new Problem(HttpStatus.BAD_REQUEST, "draft_unreadable", "This document could not be read. Open it again.");
    }

    // ---------- Text ----------

    @SuppressWarnings("unchecked")
    static List<List<Map<String, Object>>> parts(Map<String, Object> block) {
        return switch ((String) block.get("type")) {
            case "list" -> (List<List<Map<String, Object>>>) block.get("items");
            case "table" -> ((List<List<List<Map<String, Object>>>>) block.get("rows")).stream().flatMap(List::stream).toList();
            default -> List.of((List<Map<String, Object>>) block.get("runs"));
        };
    }

    /** What each part belongs to: a table cell belongs to its row, so "Rs 5,000" is read together with "Amount demanded". */
    @SuppressWarnings("unchecked")
    static List<String> lines(Map<String, Object> block) {
        if (!block.get("type").equals("table")) return parts(block).stream().map(Blocks::plain).toList();
        return ((List<List<List<Map<String, Object>>>>) block.get("rows")).stream().flatMap(row -> Collections.nCopies(row.size(), String.join(" | ", row.stream().map(Blocks::plain).toList())).stream()).toList();
    }

    static String plain(List<Map<String, Object>> runs) {
        StringBuilder text = new StringBuilder();
        runs.forEach(r -> text.append(r.get("t")));
        return text.toString();
    }

    /** One line for each paragraph, list item or table cell. */
    static String plain(Map<String, Object> block) {
        return String.join("\n", parts(block).stream().map(Blocks::plain).toList());
    }

    static String all(List<Map<String, Object>> blocks) {
        return String.join("\n", blocks.stream().map(Blocks::plain).toList());
    }

    static List<String> unfinished(String text) {
        List<String> found = new ArrayList<>();
        Matcher matcher = UNFINISHED.matcher(text);
        while (matcher.find()) found.add(matcher.group());
        return found;
    }

    /** Marks AI sentences that came back from Word unchanged, so that they still count as AI text. */
    static void markAi(List<Map<String, Object>> blocks, Map<String, String> sentences) {
        for (Map<String, Object> block : blocks) {
            if (!"paragraph".equals(block.get("type"))) continue;
            List<Map<String, Object>> runs = parts(block).getFirst();
            sentences.forEach((id, text) -> {
                for (int i = 0; i < runs.size(); i++) {
                    Map<String, Object> run = runs.get(i);
                    String whole = (String) run.get("t");
                    int at = run.containsKey("ai") || text.isBlank() ? -1 : whole.indexOf(text);
                    if (at < 0) continue;
                    List<Map<String, Object>> cut = new ArrayList<>();
                    for (String part : List.of(whole.substring(0, at), text, whole.substring(at + text.length()))) {
                        if (part.isEmpty()) continue;
                        Map<String, Object> piece = new LinkedHashMap<>(run);
                        piece.put("t", part);
                        if (part.equals(text) && cut.stream().noneMatch(c -> c.containsKey("ai"))) piece.put("ai", id);
                        cut.add(piece);
                    }
                    runs.remove(i);
                    runs.addAll(i, cut);
                    return;
                }
            });
        }
    }

    static Set<String> aiSentences(List<Map<String, Object>> blocks) {
        Set<String> ids = new LinkedHashSet<>();
        blocks.forEach(b -> parts(b).forEach(p -> p.forEach(r -> {
            if (r.get("ai") != null) ids.add((String) r.get("ai"));
        })));
        return ids;
    }
}
