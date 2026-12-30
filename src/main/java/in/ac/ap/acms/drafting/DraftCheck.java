package in.ac.ap.acms.drafting;

import in.ac.ap.acms.drafting.CaseRecord.Details;
import in.ac.ap.acms.search.Mentions;
import in.ac.ap.acms.search.Mentions.Kind;
import in.ac.ap.acms.search.Mentions.Mention;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Compares the whole text of a draft with the case, whoever wrote it. It runs on the server, when the user asks, when the draft is sent and when it is approved. */
@Component
class DraftCheck {
    /**
     * code ends the label code check.*. expected: what the case says, or the document that says it.
     * blocks: "send" stops sending and approval, null is a warning.
     */
    record Finding(String code, String blockId, String text, String expected, String blocks) {
    }

    /** Words of names that say nothing about a person. */
    static final Set<String> GENERIC = Set.of("fictional", "sample", "demo", "test", "complainant", "witness", "witnesses", "mediator", "officer", "person", "subject", "accused", "one", "two", "three", "four", "five", "the", "and", "sri", "smt", "shri", "mrs");
    private static final Set<String> SMALL = Set.of("the", "a", "an", "on", "in", "at", "by", "to", "of", "from", "with", "when", "after", "before", "then", "he", "she", "it", "they", "his", "her", "their", "this", "that", "these", "those", "and", "but", "as", "during", "no", "not", "if", "for", "there", "later", "next", "also", "soon", "finally", "again", "therefore", "however", "meanwhile", "thereafter", "while", "both", "all", "some", "every", "each", "our", "we", "i", "you", "your", "its", "who", "since", "until", "under", "here", "now", "yesterday", "today", "accused", "witness", "complainant");
    private static final Pattern NUMBERED_WITNESS = Pattern.compile("(?i)\\b(?:witness|complainant)\\s*(?:no\\.?\\s*)?\\d+\\b|సాక్షి\\s*\\d+");
    private static final Pattern DISCREET = Pattern.compile("(?i)\\bdiscreet\\s+enquir(?:y|ies)\\b"), LONG_NUMBER = Pattern.compile("(?<!\\d)(?:\\+?91[\\s-]?)?[6-9]\\d{4}[\\s-]?\\d{5}(?!\\d)");
    private static final Pattern DEMAND = Pattern.compile("(?i)\\bdemand\\w*|\\bbribe"), RECOVERY = Pattern.compile("(?i)\\b(?:recover|seiz)\\w*");
    private static final Pattern REGISTERED = Pattern.compile("(?i)\\bcase\\b.{0,30}\\bregistered\\b|\\bregistration of the case\\b"), TRAP_DAY = Pattern.compile("(?i)\\btrap (?:was |is )?(?:laid|set|conducted|carried)");
    private static final Pattern GUILT = Pattern.compile("(?i)\\b(?:is|was|are|were|found|proved|held) guilty\\b|\\bguilt (?:is|was) proved\\b|\\bconvicted\\b");

    private final NamedParameterJdbcTemplate jdbc;

    DraftCheck(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** documents: the text of the chosen documents by title, to say where a fact was found. */
    List<Finding> run(DraftType type, List<Map<String, Object>> blocks, Details c, Map<String, Object> seen, Map<String, String> documents, Collection<String> knownPeople, List<String> knownDates) {
        List<Finding> found = new ArrayList<>();
        String record = c.text(false) + "\n" + String.join("\n", c.linkedCaseNos()) + "\n" + String.join("\n", knownDates);
        Set<String> knownWords = words(record + " " + String.join(" ", c.otherWords()) + " " + String.join(" ", knownPeople));
        knownWords.addAll(DraftText.FIXED_WORDS);
        List<String> people = people(c, knownPeople);
        Secrets secrets = type == DraftType.PRESS_NOTE ? secrets(c) : null;
        for (Map<String, Object> block : blocks) {
            String id = (String) block.get("id"), type_ = (String) block.get("type");
            List<Finding> here = new ArrayList<>();
            List<List<Map<String, Object>>> parts = Blocks.parts(block);
            List<String> lines = Blocks.lines(block);
            for (int i = 0; i < parts.size(); i++) {
                String text = Blocks.plain(parts.get(i)), line = lines.get(i);
                Blocks.unfinished(text).forEach(u -> here.add(new Finding("unfinished", id, u, null, "send")));
                String rest = Blocks.UNFINISHED.matcher(text).replaceAll(" ");
                for (Mention m : Mentions.facts(rest)) fact(m, line, id, c, record, documents, here);
                // The words of a title or heading all have capital letters, so names are only looked for in the text.
                if (!Set.of("title", "heading").contains(type_)) names(rest, id, people, knownWords, documents, here);
            }
            // The whole block, so that a name cannot hide in two cells or lines.
            if (secrets != null) secrets.find(Blocks.plain(block)).forEach((code, text) -> here.add(new Finding(code, id, text, null, "send")));
            found.addAll(here.stream().distinct().toList());
        }
        if (secrets != null && found.stream().noneMatch(f -> f.code().startsWith("privacy")))
            secrets.find(Blocks.all(blocks)).forEach((code, text) -> found.add(new Finding(code, null, text, null, "send")));
        if (type == DraftType.WITNESS_NOTICE) found.addAll(NoticeCheck.of(c, blocks).run(blocks));
        c.seen().forEach((code, now) -> {
            Object before = seen.get(code);
            if (before != null && !Mentions.rupees(before.toString()).equals(now)) found.add(new Finding("case_changed", null, code, before + " → " + now, null));
        });
        return found;
    }

    private static void fact(Mention m, String text, String id, Details c, String record, Map<String, String> documents, List<Finding> found) {
        String expected = conflict(sentenceWith(text, m.text()), m, c);
        if (expected != null) {
            found.add(new Finding("differs", id, m.text(), expected, null));
            return;
        }
        if (Mentions.isIn(m, record)) return;
        String document = documents.entrySet().stream().filter(d -> Mentions.isIn(m, d.getValue())).map(Map.Entry::getKey).findFirst().orElse(null);
        String kind = m.kind().name().toLowerCase(Locale.ROOT);
        found.add(document == null ? new Finding(kind + "_unknown", id, m.text(), null, null) : new Finding("only_in_document", id, m.text(), document, null));
    }

    /** What the case records, if the sentence gives another date for the registration or the trap, or another amount for the demand or the recovery. Null if there is no difference. */
    static String conflict(String sentence, Mention m, Details c) {
        if (m.kind() == Kind.DATE) {
            String event = REGISTERED.matcher(sentence).find() ? "registeredOn" : TRAP_DAY.matcher(sentence).find() ? "trapAt" : null;
            return event == null ? null : c.value(event).filter(date -> Mentions.facts(sentence).stream().filter(x -> x.kind() == Kind.DATE).noneMatch(x -> Mentions.isIn(x, date))).orElse(null);
        }
        if (m.kind() != Kind.AMOUNT) return null;
        BigDecimal demanded = (BigDecimal) c.amounts().get("amountDemanded"), recovered = (BigDecimal) c.amounts().get("amountRecovered");
        boolean demand = DEMAND.matcher(sentence).find() && demanded != null, recovery = RECOVERY.matcher(sentence).find() && recovered != null;
        if (!demand && !recovery || demand && Mentions.sameAmount(m.text(), demanded) || recovery && Mentions.sameAmount(m.text(), recovered)) return null;
        return demand ? CaseRecord.money(demanded) : CaseRecord.money(recovered);
    }

    private static String sentenceWith(String text, String part) {
        return Arrays.stream(text.split("(?<=[.!?])\\s+(?=\\p{Lu})|\\n")).filter(s -> s.contains(part)).findFirst().orElse(text);
    }

    /** For a sentence from the AI: the case wins over a document, nobody is called guilty, and a press note gives nothing away. */
    java.util.function.Predicate<String> allowed(DraftType type, Details c) {
        Secrets secrets = type == DraftType.PRESS_NOTE ? secrets(c) : null;
        NoticeCheck notice = type == DraftType.WITNESS_NOTICE ? NoticeCheck.of(c, List.of()) : null;
        return sentence -> !GUILT.matcher(sentence).find() && Mentions.facts(sentence).stream().allMatch(m -> conflict(sentence, m, c) == null) && (secrets == null || secrets.find(sentence).isEmpty()) && (notice == null || notice.find(sentence).isEmpty());
    }

    // ---------- Names ----------

    private static List<String> people(Details c, Collection<String> knownPeople) {
        Set<String> people = new LinkedHashSet<>();
        c.accused().forEach(a -> people.add(a.name()));
        people.addAll(c.complainants());
        people.addAll(c.witnesses());
        c.value("officer").ifPresent(people::add);
        people.addAll(knownPeople);
        return people.stream().filter(p -> p.length() >= 4).toList();
    }

    private static void names(String text, String id, List<String> people, Set<String> knownWords, Map<String, String> documents, List<Finding> found) {
        String rest = text;
        for (String person : people) rest = rest.replaceAll("(?iu)(?<![\\p{L}\\p{M}])" + Pattern.quote(person) + "(?![\\p{L}\\p{M}])", " . ");
        Set<String> personWords = people.stream().flatMap(p -> words(p).stream()).filter(w -> w.length() >= 4 && !GENERIC.contains(w)).collect(Collectors.toSet());
        for (String words : Mentions.capitalised(rest)) {
            // The first word of a sentence has a capital letter too.
            List<String> written = new ArrayList<>(Arrays.asList(words.split("\\s+")));
            while (!written.isEmpty() && SMALL.contains(Mentions.normal(written.getFirst()))) written.removeFirst();
            String group = String.join(" ", written);
            List<String> all = List.of(Mentions.normal(group).split(" "));
            if (group.isEmpty()) continue;
            List<String> unknown = all.stream().filter(w -> w.length() > 1 && !knownWords.contains(w)).toList();
            if (unknown.isEmpty() && all.size() > 1 && all.stream().anyMatch(personWords::contains)) {
                // Known words in a mix that is nobody's name, such as the first name of one person and the last name of another.
                String close = closest(group, people);
                if (close != null) found.add(new Finding("name_close", id, group, close, null));
                continue;
            }
            if (unknown.isEmpty()) continue;
            String close = closest(group, people);
            if (close == null && all.size() == 1) close = unknown.getFirst().length() < 4 ? null : people.stream().filter(p -> words(p).stream().anyMatch(w -> !GENERIC.contains(w) && w.length() >= 4 && distance(w, unknown.getFirst()) <= (w.length() >= 7 ? 2 : 1))).findFirst().orElse(null);
            if (close != null) found.add(new Finding("name_close", id, group, close, null));
            else if (all.size() > 1 && unknown.size() > (all.size() == unknown.size() ? 1 : 0)) {
                String document = documents.entrySet().stream().filter(d -> (" " + Mentions.normal(d.getValue()) + " ").contains(" " + Mentions.normal(group) + " ")).map(Map.Entry::getKey).findFirst().orElse(null);
                found.add(document == null ? new Finding("name_unknown", id, group, null, null) : new Finding("only_in_document", id, group, document, null));
            }
        }
    }

    /** A name of the case that is nearly the same, or null. */
    private static String closest(String group, List<String> people) {
        String wanted = Mentions.normal(group);
        String best = null;
        double least = 0.34;
        for (String person : people) {
            String name = Mentions.normal(person);
            double difference = (double) distance(name, wanted) / Math.max(name.length(), wanted.length());
            if (difference > 0 && difference < least) {
                least = difference;
                best = person;
            }
        }
        return best;
    }

    private static int distance(String a, String b) {
        int[] row = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) row[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            int corner = row[0];
            row[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int next = Math.min(Math.min(row[j], row[j - 1]) + 1, corner + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
                corner = row[j];
                row[j] = next;
            }
        }
        return row[b.length()];
    }

    static Set<String> words(String text) {
        return new HashSet<>(Arrays.asList(Mentions.normal(text).split(" ")));
    }

    // ---------- Press notes ----------

    /** hiddenNames: complainants and witnesses of this case. others: anything about any Discreet Enquiry. What was found of those is never shown, because that would reveal the enquiry. */
    record Secrets(List<String> hiddenNames, Set<String> hiddenWords, List<String> places, List<String> others) {
        Map<String, String> find(String text) {
            Map<String, String> found = new LinkedHashMap<>();
            String normal = " " + Mentions.normal(text) + " ", squeezed = normal.replace(" ", "");
            for (String name : hiddenNames) if (contains(normal, squeezed, name) || Mentions.soundsIn(name, text)) found.putIfAbsent("privacy_person", name);
            hiddenWords.stream().filter(w -> normal.contains(" " + w + " ") || Mentions.wordSoundsIn(w, text)).findFirst().ifPresent(w -> found.putIfAbsent("privacy_person", w));
            var numbered = NUMBERED_WITNESS.matcher(text);
            if (numbered.find()) found.putIfAbsent("privacy_person", numbered.group());
            var phone = LONG_NUMBER.matcher(text);
            if (phone.find()) found.putIfAbsent("privacy_contact", phone.group());
            for (String place : places) if (contains(normal, squeezed, place)) found.putIfAbsent("privacy_place", place);
            if (DISCREET.matcher(text).find() || others.stream().anyMatch(o -> contains(normal, squeezed, o))) found.put("privacy_other", "");
            return found;
        }

        /** Also with the letters pulled apart or run together. */
        static boolean contains(String normal, String squeezed, String secret) {
            String wanted = Mentions.normal(secret), tight = wanted.replace(" ", "");
            return !wanted.isEmpty() && (normal.contains(" " + wanted + " ") || tight.length() >= 8 && squeezed.contains(tight));
        }
    }

    private Secrets secrets(Details c) {
        Map<String, Object> id = Map.of("id", c.caseId());
        List<String> names = new ArrayList<>(c.complainants());
        names.addAll(c.witnesses());
        // The accused may be named, so words of their names are not secret.
        Set<String> open = words(String.join(" ", c.accused().stream().map(CaseRecord.Person::line).toList()) + " " + c.value("unit").orElse("") + " " + c.value("district").orElse("") + " " + c.value("summary").orElse(""));
        Set<String> hiddenWords = names.stream().flatMap(n -> words(n).stream()).filter(w -> w.length() >= 4 && !GENERIC.contains(w) && !open.contains(w)).collect(Collectors.toSet());
        // Phone numbers, email and postal addresses of the same people.
        List<String> places = new ArrayList<>(c.hiddenPlaces());
        places.addAll(jdbc.queryForList("""
                select v.value from casework.case_parties p cross join lateral (select value from jsonb_each_text(p.contact_details) union all select value from jsonb_each_text(p.address)) v
                where p.case_id = :id and p.role_in_case in ('complainant', 'witness') and length(v.value) >= 6
                """, id, String.class));
        List<String> others = jdbc.queryForList("""
                with secret as (select c.case_id, c.case_no from casework.cases c join ref.case_types t using (case_type_id) where t.code = 'DISCREET_ENQUIRY')
                select case_no from secret
                union select d.subject from casework.discreet_enquiry_details d where length(d.subject) between 6 and 200
                union select p.person_name from casework.case_parties p join secret using (case_id) where length(p.person_name) >= 6 and p.role_in_case <> 'complainant'
                   and lower(p.person_name) not in (select lower(a.person_name) from casework.case_parties a where a.case_id = :id and a.role_in_case in ('accused', 'subject') and a.person_name is not null)
                """, id, String.class);
        return new Secrets(names, hiddenWords, places, others);
    }
}
