package in.ac.ap.acms.search;

import in.ac.ap.acms.search.SectionWriter.Source;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A second, stricter check for the paragraphs of official documents. SourceChecker compares a sentence with a whole passage, which lets through
 * "the complainant asked for money" when it was the accused. Here every part of a sentence must match one line of a source: its date, its people,
 * "no" and "not", and who did it. When in doubt the sentence is left out.
 */
final class LineCheck {
    /** One line. dated: the line with the date that applies to it. */
    private record Line(int source, String text, Facts facts, Facts withContext, List<Facts> clauses, boolean record) {
    }

    /** Who did something (actor), or had something done to them. */
    private record Deed(String who, String what, boolean actor) {
    }

    private static final Pattern PARTS = Pattern.compile("\\s*;\\s*|,?\\s+(?:and|but|while|although|who|which)\\s+|,\\s+(?=resulting|leading|without)");
    private static final Pattern CAUSE = Pattern.compile("(?i)\\b(?:result(?:s|ed|ing)? in|as a result|because|due to|caused?|led to|leading to|therefore|in order to|consequently|prov(?:e|es|ed|ing) that|confirm(?:s|ed|ing)?)\\b");
    private static final Pattern STARTS_WITH_PRONOUN = Pattern.compile("(?i)^(?:he|she|they|it|this|these|those|his|her|their)\\b.*");
    private static final Pattern TOKEN = Pattern.compile("[\\p{L}\\p{Nd}][\\p{L}\\p{Nd}'’-]*|[,;.:]");
    private static final Set<String> BE = Set.of("was", "were", "is", "are", "been", "be", "being"), BREAK = Set.of(",", ";", ":", "and", "but", "while", "although"), SKIP = Set.of("not", "also", "then", "later", "again", "already", "had", "has", "have", "never", "did", "subsequently", "both"),
            BEFORE_OTHERS = Set.of("from", "to", "of", "with", "for", "against", "near", "about", "between", "in", "at", "on", "under"),
            PAST = Set.of("took", "gave", "brought", "went", "told", "saw", "kept", "put", "said", "left", "came", "wrote", "held", "made", "sent", "paid", "laid", "found", "met", "got", "sold", "bought", "spoke", "caught", "had", "set", "stood", "ran", "hid", "threw");
    private static final Map<String, String> ROLES = Map.ofEntries(Map.entry("complainant", "complainant"), Map.entry("accused", "accused"), Map.entry("mediator", "mediator"), Map.entry("mediators", "mediator"), Map.entry("team", "team"), Map.entry("bureau", "team"),
            Map.entry("clerk", "clerk"), Map.entry("investigator", "investigator"), Map.entry("owner", "owner"), Map.entry("government", "government"), Map.entry("laboratory", "laboratory"));

    private static final Pattern EVIDENCE = Pattern.compile("\\b[A-Z][A-Z0-9/-]*EV-\\d+\\b");
    private static final Set<String> PEOPLE = new HashSet<>(), HARMLESS = new HashSet<>();

    static {
        ROLES.keySet().forEach(r -> PEOPLE.add(Facts.normal(r)));
        for (String word : "bribe money case record recorded official public place time date person evidence item set held during total".split(" ")) HARMLESS.add(Facts.normal(word));
    }

    private final List<Line> lines = new ArrayList<>();
    private final List<Facts> everything = new ArrayList<>();
    private final List<String> causes = new ArrayList<>();
    private final Set<Deed> deeds = new HashSet<>();
    private static final Pattern NAME_AS_RANK = Pattern.compile("(?i)\\b(investigator|complainant)(?:['’]s)? (?:designation|rank|department) (?:is|was) (?:the )?\\1\\b");
    private final Map<String, List<String>> names;
    private final boolean loose;

    /**
     * names: the names and designations in the case for "accused", "complainant" and "investigator".
     * loose: for rewording a text. New words are fine then, but nobody may change places.
     */
    LineCheck(List<Source> sources, Map<String, List<String>> names, boolean loose) {
        this.names = names;
        this.loose = loose;
        for (int i = 0; i < sources.size(); i++) {
            Source source = sources.get(i);
            boolean record = source.documentId() == null && !source.title().isEmpty();
            everything.add(new Facts(roles(source.title() + ".\n" + source.text())));
            String dated = "", speaker = source.text().matches("(?is).*\\bcomplainant\\s*:.*") || source.title().matches("(?i).*complain.*") ? "complainant" : "speaker", carried = null;
            StringBuilder all = new StringBuilder();
            for (String raw : source.text().split("\\n+|(?<=[.!?])\\s+")) {
                // In the complaint, "me" is the complainant.
                String text = speaker.equals("speaker") ? roles(raw) : roles(raw).replaceAll("\\b(?:I|me)\\b", speaker);
                Facts facts = new Facts(text);
                if (text.isBlank()) continue;
                boolean hasDate = Mentions.facts(text).stream().anyMatch(m -> m.kind() == Mentions.Kind.DATE);
                // "Date: 27 October" is the date of what follows. "Sample: ..., sealed on 15 October" speaks only of the sample.
                if (hasDate && (dated.isEmpty() || !text.matches("(?s)(?!(?i:date|entry)\\b)[^:.]{2,40}:\\s.*"))) dated = text;
                add(i, raw.strip(), text, hasDate || record ? "" : dated, source.title(), false);
                if (record && !raw.matches("(?i)(?:evidence|legal section|witness|complainant)\\b.*")) all.append(text).append("\n");
                carried = deeds(text, speaker, carried, deeds);
                causes.add(text);
            }
            // The details of a case are short lines that belong together. Dates are compared with their own line, see part().
            if (record) {
                add(i, "", all.toString(), "", source.title(), true);
                deeds.add(new Deed("accused", Facts.normal("demanded"), true));
                deeds.add(new Deed("investigator", Facts.normal("assigned"), false));
            }
        }
    }

    private void add(int source, String raw, String text, String dated, String title, boolean record) {
        lines.add(new Line(source, raw, new Facts(text), new Facts(text + "\n" + dated + "\n" + title), Arrays.stream(text.split("\\n+|(?<=[;])\\s+|,\\s+|\\s+(?=(?:and|but)\\s)")).filter(c -> !c.isBlank()).map(Facts::new).toList(), record));
    }

    /** Names and designations become the role of the person, so "Office assistant" and "the accused" are the same. */
    private String roles(String text) {
        String result = text;
        for (Map.Entry<String, List<String>> role : names.entrySet())
            for (String name : role.getValue()) if (name.length() >= 4) result = result.replaceAll("(?iu)(?<![\\p{L}\\p{M}])" + Pattern.quote(name) + "(?![\\p{L}\\p{M}])", role.getKey());
        return result.replaceAll("(?i)\\baccused(?:,? accused)+\\b", "accused").replaceAll("(?i)\\bcomplainant(?:,? complainant)+\\b", "complainant").replaceAll("(?i)\\binvestigating officers?(?: \\d+)?(?:, investigator)?|\\bIO \\d+", "investigator");
    }

    /** The places that support the sentence, as source number (from 0) and line. Empty if a part of it is not supported. */
    List<Map.Entry<Integer, String>> support(String sentence) {
        String text = roles(sentence);
        if (STARTS_WITH_PRONOUN.matcher(sentence.strip()).matches() && !loose || new Facts(text).telugu) return loose ? List.of(Map.entry(0, "")) : List.of();
        // "The officer's designation is Arjun Naidu": a name is not a designation.
        if (NAME_AS_RANK.matcher(text).find()) return List.of();
        Matcher cause = CAUSE.matcher(text);
        while (cause.find()) {
            String word = cause.group().toLowerCase(Locale.ROOT);
            if (causes.stream().noneMatch(c -> c.toLowerCase(Locale.ROOT).contains(word))) return List.of();
        }
        Set<Deed> claimed = new HashSet<>();
        deeds(text, "speaker", null, claimed);
        for (Deed deed : claimed) {
            if (deeds.contains(deed)) continue;
            // A new verb is fine when rewording, the same verb with somebody else is not.
            if (!loose || deeds.stream().anyMatch(d -> d.what().equals(deed.what()))) return List.of();
        }
        // What is said about an evidence item must be in the line of that item.
        List<String> items = EVIDENCE.matcher(text).results().map(java.util.regex.MatchResult::group).toList();
        Set<Map.Entry<Integer, String>> found = new LinkedHashSet<>();
        List<String> parts = parts(text);
        // "On 15 October the sample was collected and tested positive": readers take the date for both, so it must be right for both.
        Facts dated = loose ? null : parts.stream().map(Facts::new).filter(Facts::hasDates).findFirst().orElse(null);
        for (String part : parts) {
            Optional<Map.Entry<Integer, String>> line = part(part, items, dated);
            if (line.isEmpty()) return List.of();
            found.add(line.get());
        }
        return List.copyOf(found);
    }

    /** Parts with fewer than two important words stay with the part before. */
    private static List<String> parts(String text) {
        List<String> parts = new ArrayList<>();
        for (String part : PARTS.split(text)) {
            if (part.isBlank()) continue;
            if (!parts.isEmpty() && new Facts(part).words().size() < 2) parts.add(parts.removeLast() + ", " + part);
            else parts.add(part);
        }
        if (parts.size() > 1 && new Facts(parts.getFirst()).words().size() < 2) parts.set(0, parts.removeFirst() + ", " + parts.getFirst());
        return parts;
    }

    /** dated: the part of the sentence with a date, or null. */
    private Optional<Map.Entry<Integer, String>> part(String part, List<String> items, Facts dated) {
        Facts claim = new Facts(part);
        boolean otherDate = dated != null && !claim.hasDates();
        // "Witnesses 1, 2 and 3": each of them needs a line of their own.
        if (claim.people().size() > 1 && !claim.people().stream().allMatch(p -> lines.stream().anyMatch(l -> l.withContext().people().contains(p) && sameSense(claim, l) && claim.words().stream().filter(w -> l.facts().words().contains(w)).count() * 2 >= claim.words().size())))
            return Optional.empty();
        boolean several = claim.people().size() > 1;
        Line best = null;
        double most = 0;
        for (Line line : lines) {
            if (!items.isEmpty() && items.stream().noneMatch(line.text()::contains)) continue;
            if (line.facts().telugu || !claim.namesAreIn(everything.get(line.source()))) continue;
            boolean facts = several ? claim.datesAndNumbersAreIn(line.withContext()) : line.record() ? claim.numbersAndPeopleAreIn(line.withContext()) && datesOfTheRecord(claim, line.source()) : claim.datesAndNumbersAreIn(line.withContext()) && claim.numbersAndPeopleAreIn(line.withContext());
            if (!facts || !sameSense(claim, line) || otherDate && !hasDateOf(dated, claim, line)) continue;
            long same = claim.sharedWords(line.withContext()), all = claim.words().size(), missing = all - same;
            if (loose ? same * 2 < all : missing > Math.max(all > 2 ? 1 : 0, all / 4) || same < Math.min(2, all) || !mayBeMissing(claim, line)) continue;
            double share = all == 0 ? 1 : (double) same / all + (line.record() ? 0 : 0.01);
            if (share > most) {
                most = share;
                best = line;
            }
        }
        if (best == null) return Optional.empty();
        Line at = best;
        // The whole record supports it: show the line of the record that comes closest.
        String text = !at.record() ? at.text() : lines.stream().filter(l -> l.source() == at.source() && !l.record()).max(Comparator.comparingLong(l -> claim.sharedWords(l.facts()) + 2 * claim.sharedFacts(l.facts()))).map(Line::text).orElse("");
        return Optional.of(Map.entry(at.source(), text.length() > 400 ? text.substring(0, 399) + "…" : text));
    }

    /** One wrong word is enough to turn a sentence around, such as "negative" for "positive". A missing word must be harmless, or stand elsewhere on the same page, and never be a person. */
    private boolean mayBeMissing(Facts claim, Line line) {
        return claim.words().stream().filter(w -> !line.withContext().words().contains(w)).allMatch(w -> !PEOPLE.contains(w) && (HARMLESS.contains(w) || everything.get(line.source()).words().contains(w)));
    }

    /** A date in the case record counts only for what its own line is about. */
    private boolean datesOfTheRecord(Facts claim, int source) {
        return !claim.hasDates() || lines.stream().anyMatch(l -> l.source() == source && !l.record() && claim.datesAreIn(l.facts()) && claim.sharedWords(l.facts()) > 0);
    }

    private boolean hasDateOf(Facts dated, Facts claim, Line line) {
        return line.record() ? lines.stream().anyMatch(l -> l.source() == line.source() && !l.record() && dated.datesAreIn(l.facts()) && claim.sharedWords(l.facts()) * 2 >= claim.words().size()) : dated.datesAreIn(line.withContext());
    }

    /** "No statement was recorded" and "a statement was recorded" do not support each other. */
    private static boolean sameSense(Facts claim, Line line) {
        if (claim.negative) return line.clauses().stream().anyMatch(c -> c.negative && claim.sharedWords(c) > 0);
        long most = line.clauses().stream().mapToLong(claim::sharedWords).max().orElse(0);
        return most == 0 || line.clauses().stream().anyMatch(c -> !c.negative && claim.sharedWords(c) == most);
    }

    // ---------- Who did what ----------

    /** Adds what the people in this sentence did. Returns the person the sentence was about, because the next one may say "he". */
    private static String deeds(String text, String speaker, String before, Set<Deed> found) {
        List<String> tokens = TOKEN.matcher(text.toLowerCase(Locale.ROOT)).results().map(java.util.regex.MatchResult::group).toList();
        String subject = null, mentioned = before, verb = null;
        boolean be = false, start = true, afterVerb = false;
        for (int i = 0; i < tokens.size(); i++) {
            String word = tokens.get(i), previous = i == 0 ? "" : tokens.get(i - 1), noun = i > 1 && previous.matches("the|a|an") ? tokens.get(i - 2) : previous;
            String role = switch (word) {
                case "i", "we", "me", "us" -> speaker;
                case "he", "she", "they", "him", "them" -> mentioned;
                case "witness", "officer" -> i + 1 < tokens.size() && tokens.get(i + 1).matches("\\d+") ? word + " " + tokens.get(i + 1) : word.equals("witness") ? word : null;
                default -> ROLES.get(word);
            };
            if (BREAK.contains(word)) {
                start = true;
                afterVerb = false;
                be = false;
                continue;
            }
            if (word.equals("who")) {
                subject = mentioned;
                start = afterVerb = false;
                continue;
            }
            if (role != null) {
                if (noun.equals("by") && verb != null) found.add(new Deed(role, verb, true));
                else if (afterVerb && !BEFORE_OTHERS.contains(noun)) found.add(new Deed(role, verb, false));
                else if (!BEFORE_OTHERS.contains(noun) && !noun.equals("by")) {
                    subject = role;
                    be = false;
                }
                mentioned = role;
                start = false;
                continue;
            }
            if (SKIP.contains(word) || word.equals("the") || word.equals("a") || word.equals("an")) continue;
            if (BE.contains(word)) {
                be = true;
                start = false;
                continue;
            }
            boolean past = PAST.contains(word) || word.length() > 4 && word.endsWith("ed") && !previous.matches("the|a|an|of|in|with|two|twenty|no|all|and|\\d+");
            if (be || past) {
                verb = Facts.normal(word);
                if (subject != null) found.add(new Deed(subject, verb, !be));
                afterVerb = !be;
                be = start = false;
            } else if (start) {
                // Something else begins here, such as "and the register was seized". It is not about that person any more.
                subject = null;
                start = false;
            }
        }
        return subject == null ? mentioned : subject;
    }
}
