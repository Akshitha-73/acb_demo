package in.ac.ap.acms.drafting;

import in.ac.ap.acms.drafting.CaseRecord.Details;
import in.ac.ap.acms.drafting.DraftCheck.Finding;
import in.ac.ap.acms.search.Mentions;

import java.math.BigDecimal;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * A notice tells a witness only that they are needed. It must not mention money, the trap, evidence, other witnesses or the accused, whoever typed it.
 * It knows the words below and what the case record says. The reviewer must still read the notice.
 */
record NoticeCheck(List<String> otherPeople, Set<String> otherWords, List<String> accused, Set<String> accusedWords, List<String> evidence, List<String> trap, Set<String> amounts, String addressee) {
    private static final Pattern MONEY = Pattern.compile("(?iu)₹|\\b(?:rs|inr)\\b\\.?\\s*\\d|\\brupees?\\b|\\b(?:lakhs?|crores?)\\b|\\bbribe\\w*|రూపాయ|లంచ|లక్షల"),
            TRAP = Pattern.compile("(?iu)\\btrap(?:s|ped|ping)?\\b|\\bmarked\\s+(?:notes?|currency|money)\\b|\\bmarking\\s+powder\\b|\\bphenolphthalein\\b|\\bhand[\\s-]?wash\\w*|\\bcaught\\b|\\braid\\w*|ట్రాప్|వలపన్న"),
            EVIDENCE = Pattern.compile("(?iu)\\bevidence\\b|\\bEV-?\\d+\\b|\\bexhibits?\\b|\\b(?:seized|recovered|laboratory|forensic)\\b|సాక్ష్యాధార"),
            ACCUSED = Pattern.compile("(?iu)\\baccused\\b|\\bsuspects?\\b|నిందితు"),
            NUMBERED = Pattern.compile("(?iu)\\b(?:witness|complainant)\\s*(?:no\\.?\\s*)?\\d+\\b|సాక్షి\\s*\\d+"), COMPLAINANT = Pattern.compile("(?iu)\\bcomplainants?\\b|ఫిర్యాదుదారు"), NUMBER = Pattern.compile("\\d+(?:,\\d+)*");

    /** The witness in the line "To:" may be named. Everybody else may not. */
    static NoticeCheck of(Details c, List<Map<String, Object>> blocks) {
        String to = blocks.stream().map(Blocks::plain).filter(t -> t.strip().matches("(?is)to\\s*:.*")).findFirst().orElse("");
        List<String> people = new ArrayList<>(c.witnesses());
        people.addAll(c.complainants());
        // Only the first one who is named there: a notice goes to one person.
        String first = people.stream().filter(p -> named(to, p)).min(Comparator.comparingInt(p -> Math.max(0, Mentions.normal(to).indexOf(Mentions.normal(p))))).orElse(null);
        people.remove(first);
        Set<String> open = DraftCheck.words(Objects.toString(first, "") + " " + c.value("unit").orElse("") + " " + c.value("district").orElse("") + " " + c.value("officer").orElse(""));
        List<String> accused = c.accused().stream().map(CaseRecord.Person::name).filter(Objects::nonNull).toList();
        List<String> trap = new ArrayList<>();
        for (String code : List.of("trapAt", "incidentDate")) c.value(code).ifPresent(v -> trap.add(v.replaceAll(",.*", "")));
        for (String code : List.of("trapPlace", "incidentPlace")) c.value(code).ifPresent(trap::add);
        List<String> evidence = new ArrayList<>();
        c.evidence().forEach(e -> {
            if (e.number() != null) evidence.add(e.number());
            if (e.description() != null && e.description().length() >= 6) evidence.add(e.description());
        });
        Set<String> amounts = c.amounts().values().stream().filter(BigDecimal.class::isInstance).map(a -> ((BigDecimal) a).toBigInteger().toString()).filter(a -> a.length() >= 3).collect(Collectors.toSet());
        var numbered = NUMBERED.matcher(to);
        return new NoticeCheck(people, special(people, open), accused, special(accused, open), evidence, trap, amounts, numbered.find() ? Mentions.normal(numbered.group()) : "");
    }

    private static boolean named(String text, String person) {
        return DraftCheck.Secrets.contains(" " + Mentions.normal(text) + " ", Mentions.normal(text).replace(" ", ""), person) || Mentions.soundsIn(person, text);
    }

    private static Set<String> special(List<String> names, Set<String> open) {
        return names.stream().flatMap(n -> DraftCheck.words(n).stream()).filter(w -> w.length() >= 4 && !DraftCheck.GENERIC.contains(w) && !open.contains(w)).collect(Collectors.toSet());
    }

    List<Finding> run(List<Map<String, Object>> blocks) {
        List<Finding> found = new ArrayList<>();
        for (Map<String, Object> block : blocks) find(Blocks.plain(block)).forEach((code, text) -> found.add(new Finding(code, (String) block.get("id"), text, null, "send")));
        // Something spread over two paragraphs.
        if (found.isEmpty()) find(Blocks.all(blocks)).forEach((code, text) -> found.add(new Finding(code, null, text, null, "send")));
        return found;
    }

    /** What the text gives away, by code of the finding. */
    Map<String, String> find(String written) {
        // The blanks say "name and address of the witness" and the like.
        String text = Blocks.UNFINISHED.matcher(written).replaceAll(" ");
        Map<String, String> found = new LinkedHashMap<>();
        first(MONEY, text).ifPresent(t -> found.put("notice_amount", t));
        for (var number = NUMBER.matcher(text); number.find(); ) if (amounts.contains(number.group().replace(",", ""))) found.putIfAbsent("notice_amount", number.group());
        first(TRAP, text).ifPresent(t -> found.put("notice_trap", t));
        List<Mentions.Mention> dates = Mentions.facts(text).stream().filter(m -> m.kind() == Mentions.Kind.DATE).toList();
        for (String detail : trap) {
            // A date is compared as a date: "31 December" has the letters of "1 December" in it.
            boolean isDate = Mentions.facts(detail).stream().anyMatch(m -> m.kind() == Mentions.Kind.DATE);
            if (!isDate && detail.length() >= 6 && named(text, detail)) found.putIfAbsent("notice_trap", detail);
            dates.stream().filter(m -> Mentions.isIn(m, detail)).findFirst().ifPresent(m -> found.putIfAbsent("notice_trap", m.text()));
        }
        first(EVIDENCE, text).ifPresent(t -> found.put("notice_evidence", t));
        for (String item : evidence) if (named(text, item)) found.putIfAbsent("notice_evidence", item);
        first(ACCUSED, text).ifPresent(t -> found.put("notice_accused", t));
        person(text, accused, accusedWords).ifPresent(t -> found.putIfAbsent("notice_accused", t));
        for (var number = NUMBERED.matcher(text); number.find(); ) if (!Mentions.normal(number.group()).equals(addressee)) found.putIfAbsent("notice_person", number.group());
        person(text, otherPeople, otherWords).ifPresent(t -> found.putIfAbsent("notice_person", t));
        first(COMPLAINANT, text).ifPresent(t -> found.putIfAbsent("notice_person", t));
        return found;
    }

    private static Optional<String> first(Pattern pattern, String text) {
        var match = pattern.matcher(text);
        return match.find() ? Optional.of(match.group()) : Optional.empty();
    }

    private static Optional<String> person(String text, List<String> names, Set<String> special) {
        String normal = " " + Mentions.normal(text) + " ";
        return names.stream().filter(n -> named(text, n)).findFirst().or(() -> special.stream().filter(w -> normal.contains(" " + w + " ") || Mentions.wordSoundsIn(w, text)).findFirst());
    }
}
