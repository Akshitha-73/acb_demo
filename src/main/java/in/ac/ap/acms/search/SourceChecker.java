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
    /** A summary has no question to compare with, so more of its words must come from the passage. */
    private static final double ENOUGH_FOR_SUMMARY = 0.8;
    /** Points at an earlier sentence, which may have been left out of the summary. */
    private static final Pattern THAT_DAY = Pattern.compile("(?i)\\b(?:that|the same|same|next|following) (?:day|date)\\b|(?:ఆ|అదే|మరుసటి) రోజ");
    /** At least this share of the question's important words must be in the passage, or it is about something else. */
    private static final double ON_TOPIC = 0.4;
    private static final Pattern YES_NO_QUESTION = Pattern.compile("(?i)^\\s*(?:did|do|does|has|have|had|was|were|is|are)\\b.*");
    /** Another passage is a better source only if it matches this much better. */
    private static final double CLEARLY_BETTER = 0.2;
    static final Pattern CITATION = Pattern.compile("\\[\\s*(\\d{1,2}(?:\\s*,\\s*\\d{1,2})*)\\s*]");
    private static final Pattern FILLER = Pattern.compile("^(?:(?:therefore|thus|so|hence|in conclusion|final answer|answer)\\s*[,:]\\s*)+", Pattern.CASE_INSENSITIVE);
    private static final Pattern SAYS_NOTHING = Pattern.compile("(?i)^(?:but |however,? )?(?:the |these )?(?:passages?|documents?|files?|records?)(?: provided| found)? (?:do|does) not (?:say|mention|state|record|show|specify|contain|provide|indicate)\\b.*");

    private final Facts question;
    private final List<Source> sources;
    private final List<Facts> facts;
    /** Each passage cut into clauses, so "no" only counts for the words around it. */
    private final List<List<Facts>> lines;
    /** Every sentence of the document in order, for a summary. Empty for an ordinary answer. */
    private List<Facts> document = List.of();

    static SourceChecker forSummary(List<Source> sources, String document) {
        SourceChecker checker = new SourceChecker(sources);
        checker.document = sentences(document).stream().map(Facts::new).toList();
        return checker;
    }

    SourceChecker(List<Source> sources) {
        this("", sources);
    }

    SourceChecker(String question, List<Source> sources) {
        this.question = new Facts(question);
        this.sources = sources;
        this.facts = sources.stream().map(s -> new Facts(s.title() + ".\n" + s.caseNo() + "\n" + s.text())).toList();
        this.lines = sources.stream().map(s -> clauses(s.text())).toList();
    }

    /** The line of a source that comes closest to this sentence, to show it next to the sentence. */
    String closestLine(String sentence, int source) {
        String best = closest(sentence, source, true);
        return best.length() > 400 ? best.substring(0, 399) + "…" : best;
    }

    /** The whole line of a source that shares words or facts with this sentence, or nothing if no line does. */
    Optional<String> lineBehind(String sentence, int source) {
        return Optional.of(closest(sentence, source, false)).filter(line -> !line.isEmpty());
    }

    private String closest(String sentence, int source, boolean always) {
        Facts claim = new Facts(sentence);
        String best = "";
        long most = always ? -1 : 0;
        for (String line : sentences(sources.get(source - 1).text())) {
            Facts facts = new Facts(line);
            long shared = claim.sharedWords(facts) + 2 * claim.sharedFacts(facts);
            if (shared > most) {
                most = shared;
                best = line.strip();
            }
        }
        return best;
    }

    boolean isTranslated(String sentence, int source) {
        return new Facts(sentence).telugu != facts.get(source - 1).telugu;
    }

    /** Returns the sentence with citations that support it, or empty if no passage does. */
    Optional<Checked> check(String sentence) {
        SortedSet<Integer> cited = new TreeSet<>();
        Matcher matcher = CITATION.matcher(sentence);
        while (matcher.find()) for (String number : matcher.group(1).split("\\s*,\\s*")) cited.add(Integer.parseInt(number));
        String text = tidy(CITATION.matcher(sentence).replaceAll(" "));
        if (text.isEmpty() || SAYS_NOTHING.matcher(text).matches()) return Optional.empty();
        Facts claim = new Facts(text);
        if (!claim.hasWords() && !claim.hasHardFacts()) return Optional.empty();
        if (!document.isEmpty() && (THAT_DAY.matcher(text).find() || !claim.datesBelongTo(document))) return Optional.empty();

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
        if (claim.negative) {
            Optional<String> quote = negativeLineWithoutThePerson(claim, citations.getFirst() - 1);
            if (quote.isPresent()) return Optional.of(new Checked(quote(quote.get(), citations.getFirst()), List.of(citations.getFirst()), !cited.contains(citations.getFirst())));
        }
        return Optional.of(new Checked(withCitations(text, citations), citations, !citations.equals(List.copyOf(cited))));
    }

    /**
     * For a yes/no question such as "Did Witness 5 reply?", finds a line that says it is not recorded, such as "No reply is on file".
     * That line is quoted, because "did not reply" would say more than the document does.
     */
    Optional<Checked> recordedAbsence(String askedQuestion) {
        if (!YES_NO_QUESTION.matcher(askedQuestion).matches() || question.negative) return Optional.empty();
        for (int i = 0; i < sources.size(); i++) {
            if (facts.get(i).telugu != question.telugu || !question.hardFactsAreIn(facts.get(i)) || !isOnTopic(i)) continue;
            for (String sentence : sentences(sources.get(i).text())) {
                Facts line = new Facts(sentence);
                if (!line.negative || question.namesAnotherPersonThan(line)) continue;
                List<Facts> negativeClauses = clauses(sentence).stream().filter(c -> c.negative).toList();
                List<Facts> everywhere = lines.stream().flatMap(List::stream).toList();
                if (negativeClauses.stream().anyMatch(clause -> question.sharesWordOnlyInNegatives(clause, everywhere)))
                    return Optional.of(new Checked(quote(sentence, i + 1), List.of(i + 1), false));
            }
        }
        return Optional.empty();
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
        if (!isOnTopic(index)) return 0;
        if (!claim.hardFactsAreIn(source)) return 0;
        if (claim.negative ? !negativeIsIn(claim, index) : sourceSaysTheOpposite(claim, index)) return 0;
        double share = claim.wordsIn(source);
        // Across languages only names, borrowed words and figures can be compared, so a figure or date is required.
        if (claim.telugu != source.telugu) return claim.hasHardFacts() && (claim.sharedWords(source) > 0 || !claim.hasWords()) ? Math.max(share, 0.3) : 0;
        return share >= (document.isEmpty() ? ENOUGH_WORDS : ENOUGH_FOR_SUMMARY) ? share : 0;
    }

    /** Stops true sentences about something else, such as the time of the trap when the question is about a court. */
    private boolean isOnTopic(int index) {
        Facts source = facts.get(index);
        return !question.hasWords() || question.telugu != source.telugu || question.wordsIn(source) >= ON_TOPIC;
    }

    /** The document's sentence, if it supports a negative claim about a person but does not name that person itself. */
    private Optional<String> negativeLineWithoutThePerson(Facts claim, int index) {
        if (claim.telugu != facts.get(index).telugu) return Optional.empty();
        List<String> matching = sentences(sources.get(index).text()).stream().filter(s -> new Facts(s).negative && claim.sharedWords(new Facts(s)) > 0).toList();
        return !claim.namesSomeoneMissingFrom(new Facts(String.join("\n", matching))) ? Optional.empty() : matching.stream().findFirst();
    }

    private String quote(String sentence, int source) {
        return sources.get(source - 1).title() + ": \"" + sentence.strip().replaceFirst("[.!?]+$", "") + "\" [" + source + "].";
    }

    private static List<String> sentences(String text) {
        return Arrays.stream(text.split("\\n+|(?<=[.!?])(?<!\\b(?:Rs|No|Dr|Mr|Mrs|Sri|Smt)\\.)\\s+")).filter(s -> !s.isBlank()).toList();
    }

    private static List<Facts> clauses(String text) {
        return Arrays.stream(text.split("\\n+|(?<=[.!?;])\\s+|,\\s+|\\s+(?=(?:and|but)\\s)")).filter(l -> !l.isBlank()).map(Facts::new).toList();
    }

    /** "Did not reply" needs a line that is itself negative and about the same thing. */
    private boolean negativeIsIn(Facts claim, int index) {
        if (claim.telugu != facts.get(index).telugu) return facts.get(index).negative;
        return lines.get(index).stream().anyMatch(line -> line.negative && claim.sharedWords(line) > 0);
    }

    /** "A statement was recorded" is wrong if the closest clause says none was, or if a word is only ever used with "no". */
    private boolean sourceSaysTheOpposite(Facts claim, int index) {
        // Endings differ between languages, so "closest" is unreliable: one matching line without "not" is enough.
        if (claim.telugu != facts.get(index).telugu)
            return lines.get(index).stream().anyMatch(l -> l.negative && claim.sharedWords(l) >= 2) && lines.get(index).stream().noneMatch(l -> !l.negative && claim.sharedWords(l) > 0);
        if (claim.hasWordOnlyInNegatives(lines.get(index))) return true;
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
