package in.ac.ap.acms.agents;

import in.ac.ap.acms.search.AiClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Lets the AI put the numbers of a run into one or two sentences. It gets only the numbers, and no case. Its text is used only if every number stands
 * with the words it belongs to, and every word is one of the facts or an ordinary one. Otherwise there is no text, and the page shows its own sentence.
 */
@Component
class NoteWriter {
    private static final Logger log = LoggerFactory.getLogger(NoteWriter.class);

    /** what: the check in words. daysOf: what the days are. most: the largest number of days. place: the unit with the most cases. */
    record Facts(String what, String daysOf, int count, Integer most, String place, int placeCount) {
    }

    private static final Pattern NUMBER = Pattern.compile("\\d+"), LONGEST = Pattern.compile("\\b(?:longest|most|oldest|up to|highest|maximum|largest)\\b", Pattern.CASE_INSENSITIVE);
    private static final Set<String> USUAL = new HashSet<>(List.of(("a an the of in on at for from by with and is are was were has have been there this these that it its which found case cases unit units days day "
            + "longest most oldest up highest maximum largest among them total number being where late").split(" ")));

    private final AiClient ai;

    NoteWriter(AiClient ai) {
        this.ai = ai;
    }

    Optional<String> write(Facts f) {
        StringBuilder facts = new StringBuilder("Cases found: " + f.count() + "\nWhat they are: " + f.what());
        if (f.most() != null) facts.append("\nLongest: ").append(f.most()).append(" days ").append(f.daysOf());
        if (f.place() != null) facts.append("\nUnit with the most: ").append(f.place()).append(", ").append(f.placeCount()).append(" cases");
        String rules = """
                Put the facts into one or two short sentences. Use only the words and the numbers of the facts. Give no advice, no reasons and no opinion.
                Example facts:
                Cases found: 7
                What they are: cases with no inspection memo
                Longest: 52 days in this stage
                Unit with the most: Tirupati Range 090, 4 cases
                Example answer: Found 7 cases with no inspection memo. The longest is 52 days in this stage, and Tirupati Range 090 has the most, 4 cases.""";
        try (Stream<String> parts = ai.answer(rules, "Facts:\n" + facts)) {
            String text = parts.collect(Collectors.joining()).replace("**", "").replaceAll("\\s+", " ").strip();
            if (isTrue(text, f)) return Optional.of(text);
            log.info("The note of the AI was not used, because it did not match the numbers");
        } catch (RuntimeException e) {
            log.warn("The AI could not write the note of a run: {}", e.toString());
        }
        return Optional.empty();
    }

    static boolean isTrue(String text, Facts f) {
        if (text.isEmpty() || text.length() > 400) return false;
        Set<String> known = new HashSet<>(USUAL);
        known.addAll(words(f.what() + " " + f.daysOf() + " " + Objects.toString(f.place(), "")));
        if (!known.containsAll(words(text))) return false;
        boolean counted = false;
        for (String part : text.split("(?<=[.!?;])\\s+|,\\s+(?:and|with)\\s+")) {
            // The number in the name of a unit is not a number of cases.
            boolean named = f.place() != null && part.contains(f.place());
            String rest = named ? part.replace(f.place(), " ") : part;
            Matcher number = NUMBER.matcher(rest);
            while (number.find()) {
                String after = rest.substring(number.end());
                int n = number.group().length() > 9 ? -1 : Integer.parseInt(number.group());
                boolean days = after.matches("(?i)\\s+days?\\b.*"), cases = after.matches("(?i)\\s+(?:\\w+\\s+){0,2}cases?\\b.*") || after.matches("(?i)\\W*") && rest.matches("(?i).*\\bcases?\\b.*");
                if (days) {
                    if (f.most() == null || n != f.most() || !LONGEST.matcher(rest).find()) return false;
                } else if (!cases) return false;
                else if (named) {
                    if (n != f.placeCount()) return false;
                } else if (n == f.count()) counted = true;
                else return false;
            }
        }
        return counted;
    }

    private static Set<String> words(String text) {
        return Stream.of(text.toLowerCase(Locale.ROOT).split("[^\\p{L}]+")).filter(w -> !w.isEmpty()).collect(Collectors.toSet());
    }
}
