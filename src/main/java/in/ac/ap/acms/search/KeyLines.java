package in.ac.ap.acms.search;

import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

/** Picks the lines of a document that say most: what happened, a result, an amount or a time. Fixed rules, not the AI, and the words are the document's own. */
public final class KeyLines {
    private static final Pattern EVENT = Pattern.compile("(?i)\\b(?:asked for|demand\\w*|requested|paid|gave|given|took|taken|accept\\w*|recover\\w*|seiz\\w*|arrest\\w*|found|matched|laid|trap|positive|negative|result|sent|received|recorded|missing|delay\\w*|refused|signal|counted|admitted|denied|complained|approved|rejected|registered)\\b"
            + "|అడిగా|ఇచ్చా|తీసుకు|పెట్టా|దొరిక|స్వాధీన|లంచం|డబ్బు|ఫలిత|పాజిటివ్|నెగటివ్|నమోదు|పంపా|ఆలస్య|ట్రాప్|చెప్పా|పరిశీలించా");
    private static final Pattern OUTCOME = Pattern.compile("(?i)\\b(?:recovered|seized|arrested|matched|positive|negative|admitted|denied|destroyed)\\b|స్వాధీన|పాజిటివ్|నెగటివ్");
    private static final Pattern NOTHING_DONE = Pattern.compile("(?i)\\b(?:no|not|never|without)\\b|లేరు|లేదు|లేవు|కాలేదు|లేకుండా");
    private static final Pattern MONEY_OR_TIME = Pattern.compile("(?i)₹|\\brs\\b|రూ\\.|\\b\\d{1,2}[:.]\\d{2}\\b|\\b(?:lakh|crore)\\b");
    private static final Pattern DATE = Pattern.compile("(?i)\\b\\d{1,2}(?:/\\d{1,2}/\\d{2,4}| (?:jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)\\w*|\\s+[\\u0C00-\\u0C7F]+\\s+\\d{4})");
    /** "Date: 15 October 2026" or "Place: Range A office" names something, but tells nothing. */
    private static final Pattern FIELD = Pattern.compile("^[^:.]{2,40}:\\s.*");
    private static final int LONGEST = 260;

    private KeyLines() {
    }

    /** At most this many lines, in the order of the document. A line that already says the same is not repeated. */
    public static List<String> of(List<String> pieces, int most, String already) {
        LinkedHashSet<String> all = new LinkedHashSet<>();
        for (String piece : pieces) for (String line : piece.split("\\n+|(?<=(?<!\\b(?:Rs|No|Dr|Mr|Mrs|Sri|Smt))[.!?])\\s+")) if (line.strip().split("\\s+").length >= 4) all.add(line.strip());
        List<String> lines = List.copyOf(all);
        List<Set<String>> said = new ArrayList<>(already.isBlank() ? List.of() : Arrays.stream(already.split("(?<=[.!?])\\s+")).map(KeyLines::words).toList());
        List<Integer> chosen = new ArrayList<>();
        for (int i : IntStream.range(0, lines.size()).boxed().sorted(Comparator.<Integer>comparingInt(i -> -score(lines.get(i))).thenComparing(i -> i)).toList()) {
            // A bare heading is shown only if the document has nothing better.
            if (chosen.size() == most || score(lines.get(i)) <= 0 && !said.isEmpty()) break;
            Set<String> words = words(lines.get(i));
            if (said.stream().anyMatch(s -> words.stream().filter(s::contains).count() * 3 >= words.size() * 2)) continue;
            said.add(words);
            chosen.add(i);
        }
        return chosen.stream().sorted().map(lines::get).map(l -> l.length() <= LONGEST ? l : l.substring(0, l.lastIndexOf(' ', LONGEST) > 0 ? l.lastIndexOf(' ', LONGEST) : LONGEST) + "…").toList();
    }

    private static int score(String line) {
        long events = Math.min(3, EVENT.matcher(line).results().count());
        return (int) events * 2 + (OUTCOME.matcher(line).find() ? 2 : 0) + (MONEY_OR_TIME.matcher(line).find() ? 3 : 0) + (DATE.matcher(line).find() ? 1 : 0) + (NOTHING_DONE.matcher(line).find() ? 1 : 0) - (FIELD.matcher(line).matches() ? 3 : 0);
    }

    private static Set<String> words(String line) {
        return new HashSet<>(List.of(Mentions.normal(line).split(" ")));
    }
}
