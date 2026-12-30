package in.ac.ap.acms.search;

import in.ac.ap.acms.search.PassageSearch.Result;

import java.math.BigDecimal;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What the page shows next to an answer: the line of each source that a sentence rests on, and where two documents of one case give a
 * different time or amount. Fixed rules, not the AI. A difference is only a reason to look: the two lines can be about different events.
 */
final class SourceLines {
    /** n is the number of the source on the page. */
    record Lines(int n, List<String> lines) {
    }

    record Value(int n, String text) {
    }

    /** kind is time or amount. */
    record Difference(String kind, List<Value> values) {
    }

    record Shown(List<Lines> sources, List<Difference> differences) {
        static final Shown NOTHING = new Shown(List.of(), List.of());
    }

    private static final Pattern TIME = Pattern.compile("(?i)(?<![\\d:.])([01]?\\d|2[0-3])(?::|\\.(?=[0-5]\\d\\s*[ap]\\.?m))([0-5]\\d)(?![\\d:])(?:\\s*[ap]\\.?m\\b\\.?)?");
    private static final Pattern AMOUNT = Pattern.compile("(?i)(?:₹|\\brs\\.?|రూ\\.?)\\s*(\\d[\\d,]*(?:\\.\\d+)?)(?:\\s*(lakh|crore|లక్ష|కోట్ల|కోటి))?");
    /** So many important words must be in both lines, and half of the shorter line, before they count as being about the same thing. */
    private static final int SAME_WORDS = 2;

    private SourceLines() {
    }

    static Shown of(String answer, List<Result> results) {
        if (answer == null || answer.isBlank()) return Shown.NOTHING;
        SourceChecker checker = new SourceChecker(results.stream().map(r -> new SourceChecker.Source(r.title(), r.caseNo(), r.text())).toList());
        SortedMap<Integer, Set<String>> lines = new TreeMap<>();
        for (String sentence : sentences(answer)) {
            Matcher cited = SourceChecker.CITATION.matcher(sentence);
            String text = SourceChecker.CITATION.matcher(sentence).replaceAll(" ").trim();
            while (cited.find()) for (String number : cited.group(1).split("\\s*,\\s*")) {
                int n = Integer.parseInt(number);
                if (n >= 1 && n <= results.size()) checker.lineBehind(text, n).ifPresent(line -> lines.computeIfAbsent(n, x -> new LinkedHashSet<>()).add(line));
            }
        }
        List<Difference> differences = differences(lines, results, checker);
        return new Shown(lines.entrySet().stream().map(e -> new Lines(e.getKey(), List.copyOf(e.getValue()))).toList(), differences);
    }

    private static List<String> sentences(String answer) {
        List<String> sentences = new ArrayList<>();
        Matcher end = AnswerWriter.SENTENCE_END.matcher(answer);
        int from = 0;
        while (end.find()) {
            sentences.add(answer.substring(from, end.end()));
            from = end.end();
        }
        sentences.add(answer.substring(from));
        return sentences;
    }

    /** Compares each line behind the answer with the closest line of every other document found for the same case. The line it differs from is added to the sources. */
    private static List<Difference> differences(SortedMap<Integer, Set<String>> lines, List<Result> results, SourceChecker checker) {
        Map<String, Difference> found = new LinkedHashMap<>();
        Map<Integer, String> added = new TreeMap<>();
        for (Map.Entry<Integer, Set<String>> source : lines.entrySet()) for (String line : source.getValue())
            for (int other = 1; other <= results.size(); other++) {
                Result mine = results.get(source.getKey() - 1), theirs = results.get(other - 1);
                if (Objects.equals(mine.documentId(), theirs.documentId()) || !mine.caseUuid().equals(theirs.caseUuid())) continue;
                String closest = checker.lineBehind(line, other).orElse(null);
                if (closest == null || !sameThing(line, closest)) continue;
                for (String kind : List.of("time", "amount")) {
                    Map<BigDecimal, String> here = values(kind, line), there = values(kind, closest);
                    if (here.isEmpty() || there.isEmpty() || here.keySet().stream().anyMatch(there::containsKey)) continue;
                    Value a = new Value(source.getKey(), here.values().iterator().next()), b = new Value(other, there.values().iterator().next());
                    List<Value> both = a.n() < b.n() ? List.of(a, b) : List.of(b, a);
                    if (found.putIfAbsent(kind + both, new Difference(kind, both)) == null) added.put(other, closest);
                }
            }
        added.forEach((n, line) -> lines.computeIfAbsent(n, x -> new LinkedHashSet<>()).add(line));
        return List.copyOf(found.values());
    }

    private static boolean sameThing(String line, String other) {
        Facts a = new Facts(line), b = new Facts(other);
        long shared = a.sharedWords(b);
        return !a.namesAnotherPersonThan(b) && shared >= SAME_WORDS && shared * 2 >= Math.min(a.words().size(), b.words().size());
    }

    /** The figures in a form that can be compared, with the words of the document. */
    private static Map<BigDecimal, String> values(String kind, String line) {
        Map<BigDecimal, String> values = new LinkedHashMap<>();
        Matcher m = (kind.equals("time") ? TIME : AMOUNT).matcher(line);
        while (m.find()) values.putIfAbsent(kind.equals("time") ? minutes(m) : rupees(m), m.group().strip());
        return values;
    }

    /** On a twelve-hour clock, because one document writes 2:30 pm, another 14:30 and a third only 2:30. */
    private static BigDecimal minutes(Matcher m) {
        return BigDecimal.valueOf(Integer.parseInt(m.group(1)) % 12 * 60L + Integer.parseInt(m.group(2)));
    }

    private static BigDecimal rupees(Matcher m) {
        String unit = m.group(2) == null ? "" : m.group(2).toLowerCase(Locale.ROOT);
        BigDecimal times = unit.isEmpty() ? BigDecimal.ONE : unit.equals("lakh") || unit.equals("లక్ష") ? BigDecimal.valueOf(100_000) : BigDecimal.valueOf(10_000_000);
        return new BigDecimal(m.group(1).replace(",", "")).multiply(times).stripTrailingZeros();
    }
}
