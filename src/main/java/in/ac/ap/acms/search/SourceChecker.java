package in.ac.ap.acms.search;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Decides whether a passage supports a sentence, using rules a person can follow rather than a similarity score.
 * It catches wrong figures, dates, people and negatives. It cannot catch every change of meaning.
 */
final class SourceChecker {
    record Source(String title, String caseNo, String text) {
    }

    record Checked(String text, List<Integer> citations, boolean corrected) {
    }

    /** At least this share of a sentence's important words must be in the passage. */
    private static final double ENOUGH_WORDS = 0.65;
    /** Another passage is a better source only if it matches this much better. */
    private static final double CLEARLY_BETTER = 0.2;
    static final Pattern CITATION = Pattern.compile("\\[\\s*(\\d{1,2}(?:\\s*,\\s*\\d{1,2})*)\\s*]");
    private static final Pattern FILLER = Pattern.compile("^(?:(?:therefore|thus|so|hence|in conclusion|final answer|answer)\\s*[,:]\\s*)+", Pattern.CASE_INSENSITIVE);
    private static final Pattern SAYS_NOTHING = Pattern.compile("(?i)^(?:but |however,? )?(?:the |these )?(?:passages?|documents?|files?|records?)(?: provided| found)? (?:do|does) not (?:say|mention|state|record|show|specify|contain|provide|indicate)\\b.*");

    private final List<Source> sources;
    private final List<Facts> facts;
    /** Each passage cut into clauses, so "no" only counts for the words around it. */
    private final List<List<Facts>> lines;

    SourceChecker(List<Source> sources) {
        this.sources = sources;
        this.facts = sources.stream().map(s -> new Facts(s.title() + ".\n" + s.caseNo() + "\n" + s.text())).toList();
        this.lines = sources.stream().map(s -> Arrays.stream(s.text().split("\\n+|(?<=[.!?;])\\s+|,\\s+|\\s+(?=(?:and|but)\\s)")).filter(l -> !l.isBlank()).map(Facts::new).toList()).toList();
    }

    /** Returns the sentence with citations that support it, or empty if no passage does. */
    Optional<Checked> check(String sentence) {
        SortedSet<Integer> cited = new TreeSet<>();
        Matcher matcher = CITATION.matcher(sentence);
        while (matcher.find()) for (String number : matcher.group(1).split("\\s*,\\s*")) cited.add(Integer.parseInt(number));
        String text = tidy(CITATION.matcher(sentence).replaceAll(" "));
        if (text.isEmpty()) return Optional.empty();
        Facts claim = new Facts(text);
        if (!claim.hasWords() && !claim.hasHardFacts()) return Optional.empty();

        double best = 0;
        int bestSource = 0;
        for (int i = 1; i <= sources.size(); i++) {
            double support = support(claim, i - 1);
            if (support > best) {
                best = support;
                bestSource = i;
            }
        }
        if (bestSource == 0) return Optional.empty();
        double needed = best - CLEARLY_BETTER;
        List<Integer> good = cited.stream().filter(n -> n >= 1 && n <= sources.size() && support(claim, n - 1) > 0 && support(claim, n - 1) >= needed).toList();
        List<Integer> citations = good.isEmpty() ? List.of(bestSource) : good;
        return Optional.of(new Checked(withCitations(text, citations), citations, !citations.equals(List.copyOf(cited))));
    }

    /** "The documents do not say ..." is allowed without a citation, unless a passage does say it. */
    Optional<String> checkSaysNothing(String sentence) {
        String text = tidy(CITATION.matcher(sentence).replaceAll(" ")).replaceFirst("(?i)^(?:but |however,? )", "").replaceFirst("(?i)^(?:the |these )?(?:passages?|documents?|files?|records?)(?: provided| found)? (?:do|does) not", "The documents do not");
        if (!SAYS_NOTHING.matcher(text).matches()) return Optional.empty();
        String topic = text.replaceFirst("(?i)^The documents do not \\w+(?: whether| if| that| any| about)?", "");
        Facts claim = new Facts(topic);
        for (int i = 0; i < sources.size(); i++)
            for (Facts line : lines.get(i))
                if (claim.hasWords() && claim.telugu == line.telugu && claim.wordsIn(line) >= 0.5 && line.sharedWords(claim) > 0) return Optional.empty();
        return Optional.of(text.endsWith(".") ? text : text + ".");
    }

    private double support(Facts claim, int index) {
        Facts source = facts.get(index);
        if (!claim.hardFactsAreIn(source)) return 0;
        if (claim.negative ? !negativeIsIn(claim, index) : sourceSaysTheOpposite(claim, index)) return 0;
        double share = claim.wordsIn(source);
        // Across languages only names, borrowed words and figures can be compared, so a figure or date is required.
        if (claim.telugu != source.telugu) return claim.hasHardFacts() && (claim.sharedWords(source) > 0 || !claim.hasWords()) ? Math.max(share, 0.3) : 0;
        return share >= ENOUGH_WORDS ? share : 0;
    }

    /** "Did not reply" needs a line that is itself negative and about the same thing. */
    private boolean negativeIsIn(Facts claim, int index) {
        if (claim.telugu != facts.get(index).telugu) return facts.get(index).negative;
        return lines.get(index).stream().anyMatch(line -> line.negative && claim.sharedWords(line) > 0);
    }

    /** "A statement was recorded" is wrong if the closest clause says none was, or if a word is only ever used with "no". */
    private boolean sourceSaysTheOpposite(Facts claim, int index) {
        if (claim.telugu == facts.get(index).telugu && claim.hasWordOnlyInNegatives(lines.get(index))) return true;
        long closest = 0;
        boolean onlyNegative = false;
        for (Facts line : lines.get(index)) {
            long shared = claim.sharedWords(line) + claim.sharedFacts(line);
            if (shared > closest) {
                closest = shared;
                onlyNegative = line.negative;
            } else if (shared == closest && !line.negative) onlyNegative = false;
        }
        return closest >= 2 && onlyNegative;
    }

    /** Removes "Therefore,", "Answer:" and a copied document heading. */
    private String tidy(String text) {
        String tidy = text.replaceAll("\\s+", " ").replaceAll("\\s+([.,;:!?])", "$1").trim();
        String before;
        do {
            before = tidy;
            tidy = FILLER.matcher(tidy).replaceFirst("").replaceFirst("^[-*•#\\s]+", "");
            for (Source source : sources) {
                String heading = "(?i)^" + Pattern.quote(source.title()) + "(?:, case " + Pattern.quote(source.caseNo()) + ")?:\\s*";
                tidy = tidy.replaceFirst(heading, "");
            }
        } while (!tidy.equals(before));
        return tidy.isEmpty() ? tidy : tidy.substring(0, 1).toUpperCase(Locale.ROOT) + tidy.substring(1);
    }

    private static String withCitations(String text, List<Integer> citations) {
        StringBuilder marks = new StringBuilder(" ");
        citations.forEach(n -> marks.append('[').append(n).append(']'));
        Matcher end = Pattern.compile("[.!?]+$").matcher(text);
        return end.find() ? text.substring(0, end.start()) + marks + end.group() : text + marks + ".";
    }
}
