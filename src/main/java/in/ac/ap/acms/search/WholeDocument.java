package in.ac.ap.acms.search;

import in.ac.ap.acms.search.PassageSearch.Result;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * One document, read from start to end. The passages are in reading order and overlap a little. The text has no repeats.
 * Recognises questions about a document as a whole, such as "What is this document about?" or "Summarise this".
 * Every word must be a general one: "Summarise what Witness 4 said" is about a detail, so it is searched like any other question.
 */
public record WholeDocument(List<Result> passages, String text) {
    static final int MAX_PARTS = 30;
    private static final int SMALLEST_PART = 500, LARGEST_PART = 2500;
    /** At least one of these must be in the question. Telugu words are matched on their beginning, because endings are added to them. */
    private static final Pattern ASKS = Pattern.compile("\\b(?:about|summar(?:y|ies|i[sz]e|i[sz]ed)|overview|gist|outline|(?:main|key|important) (?:points?|facts?|details?)|tl;?dr|describe|explain|says?|contains?|in it|purpose)\\b"
            + "|సారాంశ|సంక్షిప్త|సంగ్రహ|ముఖ్యాంశ|ముఖ్యమైన|దేని|దేనికి|గురించి|వివరించ|ఏముంది|ఏం ఉంది|ఏమి ఉంది");
    private static final Set<String> GENERAL = Set.of(("what is s are does do was the this that a an it its in of for to me my us and please can could would you i want need give tell show write make get "
            + "document documents file files record paper text pdf case page pages whole entire full complete all about summary summaries summarise summarize summarised summarized overview gist outline main key important point points "
            + "fact facts detail details tldr tl dr describe explain say says contain contains purpose short brief briefly quick simple simply words sentences few english telugu content contents").split(" "));
    private static final Pattern GENERAL_TELUGU = Pattern.compile("(?:ఈ|పత్ర|డాక్యుమెంట|ఫైల|దేని|గురించి|ఏమి|ఏం|ఏముంది|ఉంది|ఉన్న|సారాంశ|సంక్షిప్త|సంగ్రహ|ముఖ్య|విషయ|అంశ|వివర|చెప్ప|ఇవ్వ|రాయ|తెలుప|తెలియజే|దయచేసి|క్లుప్త|మొత్తం|పూర్తి|సంబంధించి|నాకు|లో|యొక్క).*");

    /** The start and end say where each passage lies in the document. */
    static WholeDocument of(List<Result> passages, List<int[]> places) {
        StringBuilder text = new StringBuilder();
        int end = 0;
        for (int i = 0; i < passages.size(); i++) {
            int start = places.get(i)[0];
            String content = passages.get(i).text();
            if (start >= end) text.append(i == 0 ? "" : "\n").append(content);
            else if (end - start < content.length()) text.append(content, end - start, content.length());
            end = Math.max(end, start + content.length());
        }
        return new WholeDocument(passages, text.toString());
    }

    /** About six parts for a normal document. A part ends only after a full sentence, so a heading or date stays with the text below it. */
    List<String> parts() {
        int size = Math.clamp(text.length() / 6, SMALLEST_PART, LARGEST_PART);
        List<String> parts = new ArrayList<>();
        StringBuilder part = new StringBuilder(), waiting = new StringBuilder();
        for (String piece : text.split("(?<=\\n)|(?<=[.!?]) ")) {
            waiting.append(piece).append(piece.endsWith("\n") ? "" : " ");
            boolean complete = piece.strip().matches("(?s).*[.!?]") || waiting.length() > size;
            if (!complete) continue;
            if (!part.isEmpty() && part.length() + waiting.length() > size) {
                parts.add(part.toString());
                part.setLength(0);
            }
            part.append(waiting);
            waiting.setLength(0);
        }
        part.append(waiting);
        if (!part.toString().isBlank()) parts.add(part.toString());
        return parts;
    }

    /** Words from the document's own title are allowed, as in "Summarise the case diary". */
    static boolean isAsked(String question, String title) {
        String text = question.toLowerCase(Locale.ROOT);
        if (!ASKS.matcher(text).find()) return false;
        Set<String> titleWords = Set.of(words(title.toLowerCase(Locale.ROOT)).distinct().toArray(String[]::new));
        return words(text).allMatch(w -> GENERAL.contains(w) || titleWords.contains(w) || GENERAL_TELUGU.matcher(w).matches());
    }

    private static Stream<String> words(String text) {
        return Arrays.stream(text.replaceAll("[\\u200C\\u200D]", "").split("[^\\p{L}\\p{M}\\p{Nd}]+")).filter(w -> !w.isEmpty());
    }
}
