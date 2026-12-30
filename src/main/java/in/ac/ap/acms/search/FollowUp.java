package in.ac.ap.acms.search;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Reads a question in a chat: which case it is about, and which words of the question before it are missing. Fixed rules, no AI.
 * Only earlier questions are used. An earlier answer is never a source: every question is searched and checked again.
 */
final class FollowUp {
    record Case(UUID id, String no) {
    }

    /** asked: the last question as it was understood. person: "accused", "officer", "supervisor" or "complainant" if it asked for exactly that person. known: the cases this chat talked about, the newest first. */
    record Earlier(String asked, String person, List<Case> known) {
        static final Earlier NONE = new Earlier(null, null, List.of());
    }

    /**
     * asked: the question for the search. rewritten: words of the last question were added, which the user must see. topic: what the chat talks about from now on.
     * within: search only this case. choices: not null if the user must say which case, with the ones to offer first.
     */
    record Reading(String asked, boolean rewritten, Case topic, boolean switched, Case within, List<Case> choices) {
    }

    private static final Pattern MANY_CASES = p("\\b(?:all|other|any|which|every|how many|list|my) (?:my |the |open |pending |of the )*cases\\b|అన్ని కేసు|ఏ కేసు|ఇతర కేసు"),
            OTHER_CASE = p("\\b(?:the )?(?:other|previous|earlier) (?:case|one)\\b|(?:మరో|ఇంకో|ముందటి|వేరే) కేసు"), THAT_CASE = p("\\b(?:that|first|last|second) (?:case|one)\\b|ఆ కేసు"),
            REFERS = p("\\b(?:it|its|this case|this one|that case|that one)\\b|(?:ఈ|ఆ) కేసు|(?<![\\p{L}\\p{M}])(?:దాని|దీని|అది|ఇది)");
    /** "What about DEMO-013?", "And in DEMO-013?", "DEMO-013": the last question again, for another case. */
    private static final Pattern SAME = p("(?:(?:and|so|now|ok|okay|what about|how about|the|same|question|for|in|of|also|too|case|one|మరి|సంగతి ఏమిటి|సంగతి|లో|కి|కూడా|అదే ప్రశ్న|అదే|కేసు)(?: |$))*");
    private static final String WORD = "at what time|what time|what date|on which date|how much|how many|how long|by whom|when|where|who|whom|why|how", WORD_TELUGU = "ఎప్పుడు|ఎక్కడ|ఎవరు|ఎంత|ఎందుకు|ఎలా";
    /** "And when?": the last question with another question word. */
    private static final Pattern ONLY_WORD = p("(?:(?:and|but|so|ok|మరి) )?(" + WORD + "|" + WORD_TELUGU + ")(?: (?:was|is) (?:it|that|this))?"), FIRST_WORD = p("^(?:(?:and|so|but) )?(?:" + WORD + "|what|which)(?: and (?:" + WORD + "))?\\b"), ANY_TELUGU_WORD = p(WORD_TELUGU + "|ఏమిటి");
    /** "What about the supervisor?" and "And the supervisor?" */
    private static final Pattern WHAT_ABOUT = p("^(?:(?:and|so|ok) )?(?:what|how) about (?=\\S)"), AND = p("^(?:and|also|మరి),? (?=\\S)");
    private static final Pattern WHOSE = p("\\b(?:his|her|their)\\b"), WHO = p("\\b(?:he|she|they|him)\\b"), WHOSE_TELUGU = p("(?<![\\p{L}\\p{M}])(?:అతని|ఆమె|వారి|ఆయన)(?![\\p{L}\\p{M}])");
    private static final Map<String, String> PERSON = Map.of("accused", "the accused", "officer", "the investigating officer", "supervisor", "the supervisor", "complainant", "the complainant"),
            PERSON_TELUGU = Map.of("accused", "నిందితుడి", "officer", "దర్యాప్తు అధికారి", "supervisor", "పర్యవేక్షణ అధికారి", "complainant", "ఫిర్యాదుదారు");

    private FollowUp() {
    }

    private static Pattern p(String words) {
        return Pattern.compile(words, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    /** The case numbers of a text in capital letters. Telugu digits count too. */
    static Set<String> numbers(String text) {
        return PassageSearch.CASE_NUMBER.matcher(latin(text)).results().map(m -> m.group().toUpperCase(Locale.ROOT)).collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private static String latin(String text) {
        StringBuilder result = new StringBuilder();
        text.chars().forEach(c -> result.append(c >= 0x0C66 && c <= 0x0C6F ? (char) ('0' + c - 0x0C66) : (char) c));
        return result.toString();
    }

    /**
     * visible: the cases named in the question that this user can open, by number. Another number is treated like one that does not exist.
     * chosen: the user has just answered "Which case?", so it is not asked again.
     */
    static Reading read(String typed, Case topic, Map<String, Case> visible, Earlier earlier, boolean chosen) {
        String question = latin(typed).replaceAll("\\s+", " ").strip();
        Set<String> numbers = numbers(question);
        // Two cases: both are searched, and after that "it" would be unclear.
        if (numbers.size() > 1) return new Reading(question, false, null, false, null, null);
        Case now = topic;
        boolean other = false;
        String rest = question;
        if (numbers.size() == 1) {
            now = visible.get(numbers.iterator().next());
            if (now == null) return new Reading(question, false, topic, false, null, null);
            rest = PassageSearch.CASE_NUMBER.matcher(question).replaceAll(" ");
        } else if (MANY_CASES.matcher(question).find()) {
            return new Reading(question, false, topic, false, null, null);
        } else if (!chosen && OTHER_CASE.matcher(question).find()) {
            List<Case> others = earlier.known().stream().filter(c -> !c.equals(topic)).toList();
            if (others.size() != 1) return unclear(question, topic, others.isEmpty() ? earlier.known() : others);
            now = others.getFirst();
            other = true;
        } else if (!chosen && THAT_CASE.matcher(question).find() && earlier.known().size() > 1) {
            return unclear(question, topic, earlier.known());
        }
        if (other || chosen) rest = THAT_CASE.matcher(OTHER_CASE.matcher(rest).replaceAll(" ")).replaceAll(" ");
        String words = rest.replaceAll("[?.,!:;\u201c\u201d\"]", " ").replaceAll("\\s+", " ").strip();
        Matcher word = ONLY_WORD.matcher(words);
        boolean onlyWord = word.matches(), same = !onlyWord && SAME.matcher(words).matches();
        if (now == null && !chosen && (onlyWord || same || AND.matcher(question).find() || REFERS.matcher(question).find()))
            return unclear(question, null, earlier.known());
        String asked = question;
        boolean rewritten = false;
        if (earlier.asked() != null && (onlyWord || same && (numbers.size() == 1 || other || chosen))) {
            asked = forCase(onlyWord ? withWord(word.group(1), earlier.asked()) : earlier.asked(), now);
            rewritten = true;
        } else {
            String start = WHAT_ABOUT.matcher(question).replaceFirst("What is ");
            // "What about DEMO-013?" as the first question is a wish for its summary.
            if (!start.equals(question) && !same) {
                asked = start;
                rewritten = true;
            }
            asked = AND.matcher(asked).replaceFirst("");
            if (other) asked = OTHER_CASE.matcher(asked).replaceAll(Matcher.quoteReplacement(now.no()));
            if (earlier.person() != null) {
                String person = PERSON.get(earlier.person()), named = asked;
                named = WHOSE.matcher(named).replaceAll(person + "'s");
                named = WHO.matcher(named).replaceAll(person);
                named = WHOSE_TELUGU.matcher(named).replaceAll(PERSON_TELUGU.get(earlier.person()));
                if (!named.equals(asked)) rewritten = true;
                asked = named;
            }
        }
        if (!asked.isEmpty()) asked = asked.substring(0, 1).toUpperCase(Locale.ROOT) + asked.substring(1);
        return new Reading(asked, rewritten || other, now, now != null && !now.equals(topic), now == null || numbers(asked).contains(now.no().toUpperCase(Locale.ROOT)) ? null : now, null);
    }

    private static Reading unclear(String question, Case topic, List<Case> choices) {
        return new Reading(question, false, topic, false, null, choices);
    }

    private static String withWord(String word, String question) {
        if (p(WORD_TELUGU).matcher(word).matches()) {
            Matcher old = ANY_TELUGU_WORD.matcher(question);
            return old.find() ? old.replaceFirst(word) : question + " " + word;
        }
        Matcher old = FIRST_WORD.matcher(question);
        return old.find() ? old.replaceFirst(word) : word + " " + question;
    }

    private static String forCase(String question, Case now) {
        return now == null || numbers(question).size() != 1 ? question : PassageSearch.CASE_NUMBER.matcher(question).replaceAll(Matcher.quoteReplacement(now.no()));
    }
}
