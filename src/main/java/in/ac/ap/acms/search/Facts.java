package in.ac.ap.acms.search;

import java.math.BigDecimal;
import java.util.*;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The checkable facts in a text: case numbers, dates, amounts, numbered people, names and important words, in English or Telugu. */
final class Facts {
    private static final String TELUGU = "[\\u0C00-\\u0C7F]";
    private static final Pattern CASE_NUMBER = Pattern.compile("\\b(?:ACB/\\d{4}/\\d+|ACB-\\d{4}-[0-9A-F]{8}|DEMO-\\d+)\\b", Pattern.CASE_INSENSITIVE);
    private static final List<String> MONTHS = List.of("jan(?:uary)?|జనవరి", "feb(?:ruary)?|ఫిబ్రవరి", "mar(?:ch)?|మార్చి", "apr(?:il)?|ఏప్రిల్", "may|మే",
            "june?|జూన్", "july?|జూలై|జులై", "aug(?:ust)?|ఆగస్టు?|ఆగష్టు", "sep(?:t(?:ember)?)?|సెప్టెంబరు?్?", "oct(?:ober)?|అక్టోబరు?్?", "nov(?:ember)?|నవంబరు?్?", "dec(?:ember)?|డిసెంబరు?్?");
    private static final String MONTH = "(" + String.join("|", MONTHS) + ")(?![a-z])";
    private static final Pattern DAY_MONTH = Pattern.compile("\\b(\\d{1,2})(?:st|nd|rd|th)?\\s+(?:of\\s+)?" + MONTH + "(?:,?\\s+(\\d{4}))?");
    private static final Pattern MONTH_DAY = Pattern.compile("(?<![a-z])" + MONTH + "\\s+(\\d{1,2})(?:st|nd|rd|th)?(?!\\d)(?:,?\\s+(\\d{4}))?");
    private static final Pattern ISO_DATE = Pattern.compile("\\b(\\d{4})-(\\d{1,2})-(\\d{1,2})\\b");
    private static final Pattern NUMERIC_DATE = Pattern.compile("\\b(\\d{1,2})[/.-](\\d{1,2})[/.-](\\d{4})\\b");
    private static final Pattern NUMBERED_PERSON = Pattern.compile("(witness(?:es)?|సాక్షి|officer|\\bio)\\s+(\\d+(?:\\s*(?:,|and|&|or|మరియు)\\s*(?:and\\s+)?\\d+)*)\\b");
    private static final Pattern NUMBER = Pattern.compile("(\\d+(?:[:.,]\\d+)*)(?:\\s*(lakhs?|crores?|లక్ష|కోట్ల|కోటి))?");
    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{M}\\u200C\\u200D]+");
    private static final Pattern NAME = Pattern.compile("(?<![\\p{L}\\p{Nd}])\\p{Lu}[\\p{L}]*");
    private static final Pattern NOT = Pattern.compile("\\b(?:no|not|never|none|nobody|without|cannot|nor)\\b|n['’]t\\b|లేదు|లేరు|లేవు|కాదు|లేక");
    private static final List<String> NUMBER_WORDS = List.of("two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve");
    private static final Set<String> COMMON = Set.of(("a an the and or but if of in on at to by for from with as is are was were be been being has have had do does did it its he she they them his her their "
            + "that this these those there which who whom whose what when where why how not no never none yes i me my we our you your will would can could may might should also only any all into over up out after before "
            + "ఎప్పుడు ఎవరు ఎంత ఎన్ని ఎక్కడ ఏమిటి ఏమి ఎందుకు ఎలా ఏది than then so such per about according states stated state says said say mentions mentioned passage passages document documents case during one am pm rs rupees rupee lakh lakhs crore crores").split(" "));
    /** Words that mean the same in case files. Each row counts as one word. */
    private static final Map<String, String> SAME = new HashMap<>();

    static {
        for (String row : List.of("find found recover recovered seize seized locate located discover", "ask asked demand demanded request requested", "give gave given hand handed submit submitted provide provided",
                "money cash amount", "reply replied respond responded response answer answered", "send sent issue issued", "take took taken", "pay paid payment", "lay laid conduct conducted",
                "correct proper properly order complete completed", "paper papers", "employee accused", "laboratory lab", "test testing")) {
            String[] words = row.split(" ");
            for (String word : words) SAME.put(stem(word), stem(words[0]));
        }
    }

    private record Date(int day, int month, Integer year) {
    }

    final boolean telugu;
    final boolean negative;
    private final Set<String> caseNumbers = new HashSet<>();
    private final Set<Date> dates = new HashSet<>();
    private final Set<String> people = new HashSet<>();
    private final Set<String> numbers = new HashSet<>();
    private final Set<String> allNumbers = new HashSet<>();
    private final Set<String> names = new HashSet<>();
    private final Set<String> words = new LinkedHashSet<>();
    private final Set<String> sounds = new HashSet<>();
    private final Set<String> labels = new HashSet<>();

    Facts(String original) {
        String text = original.replace("\u200C", "").replace("\u200D", "");
        telugu = text.codePoints().anyMatch(c -> c >= 0x0C00 && c <= 0x0C7F);
        StringBuilder digits = new StringBuilder();
        text.chars().forEach(c -> digits.append(c >= 0x0C66 && c <= 0x0C6F ? (char) ('0' + c - 0x0C66) : (char) c));
        String rest = take(digits.toString(), CASE_NUMBER, m -> caseNumbers.add(m.group().toUpperCase(Locale.ROOT)));
        findNames(rest);
        rest = rest.toLowerCase(Locale.ROOT);
        negative = NOT.matcher(rest).find();
        NUMBER.matcher(rest).results().forEach(m -> allNumbers.add(plain(m.group(1))));
        rest = take(rest, ISO_DATE, m -> addDate(m.group(3), Integer.parseInt(m.group(2)), m.group(1)));
        rest = take(rest, NUMERIC_DATE, m -> addDate(m.group(1), Integer.parseInt(m.group(2)), m.group(3)));
        rest = take(rest, DAY_MONTH, m -> addDate(m.group(1), month(m.group(2)), m.group(3)));
        rest = take(rest, MONTH_DAY, m -> addDate(m.group(2), month(m.group(1)), m.group(3)));
        rest = take(rest, NUMBERED_PERSON, m -> {
            labels.add(normal(m.group(1)));
            String kind = m.group(1).startsWith("w") || m.group(1).startsWith("స") ? "witness " : "officer ";
            for (String number : m.group(2).split("\\D+")) if (!number.isEmpty()) people.add(kind + number);
        });
        rest = take(rest, NUMBER, m -> numbers.add(value(m.group(1), m.group(2))));
        WORD.matcher(rest).results().map(MatchResult::group).forEach(this::addWord);
    }

    /** Case numbers, dates, amounts, numbered people and names must all be in the source. Similar wording cannot make up for a missing one. */
    boolean hardFactsAreIn(Facts source) {
        return source.caseNumbers.containsAll(caseNumbers) && source.people.containsAll(people)
                && dates.stream().allMatch(source::hasDate)
                && numbers.stream().allMatch(n -> source.numbers.contains(n) || source.allNumbers.contains(n))
                && names.stream().allMatch(name -> source.words.contains(normal(name)) || source.hasSound(name));
    }

    // The same facts one by one, for LineCheck.

    Set<String> words() {
        return words;
    }

    Set<String> people() {
        return people;
    }

    boolean hasDates() {
        return !dates.isEmpty();
    }

    boolean datesAreIn(Facts source) {
        return dates.stream().allMatch(source::hasDate);
    }

    boolean datesAndNumbersAreIn(Facts source) {
        return datesAreIn(source) && numbers.stream().allMatch(n -> source.numbers.contains(n) || source.allNumbers.contains(n)) && source.caseNumbers.containsAll(caseNumbers);
    }

    boolean numbersAndPeopleAreIn(Facts source) {
        return numbers.stream().allMatch(n -> source.numbers.contains(n) || source.allNumbers.contains(n)) && source.people.containsAll(people);
    }

    boolean namesAreIn(Facts source) {
        return names.stream().allMatch(name -> source.words.contains(normal(name)) || source.hasSound(name));
    }

    boolean hasHardFacts() {
        return !caseNumbers.isEmpty() || !dates.isEmpty() || !people.isEmpty() || !numbers.isEmpty();
    }

    boolean hasWords() {
        return !words.isEmpty();
    }

    /** The share of this text's important words that the source also has, from 0 to 1. */
    double wordsIn(Facts source) {
        return words.isEmpty() ? 1 : (double) sharedWords(source) / words.size();
    }

    long sharedWords(Facts source) {
        return words.stream().filter(word -> source.hasWord(word) || (telugu != source.telugu && source.hasSound(word))).count();
    }

    private boolean hasWord(String word) {
        return words.contains(word) || labels.contains(word) || hasStart(word);
    }

    boolean hasWordOnlyInNegatives(List<Facts> clauses) {
        return words.stream().anyMatch(word -> {
            List<Facts> using = clauses.stream().filter(clause -> clause.hasWord(word)).toList();
            return !using.isEmpty() && using.stream().allMatch(clause -> clause.negative);
        });
    }

    /** True if the clause has one of these words, and that word is only ever used with "no" or "not". */
    boolean sharesWordOnlyInNegatives(Facts clause, List<Facts> clauses) {
        return words.stream().filter(clause::hasWord).anyMatch(word -> clauses.stream().filter(c -> c.hasWord(word)).allMatch(c -> c.negative));
    }

    boolean namesAnotherPersonThan(Facts other) {
        return !people.isEmpty() && !other.people.isEmpty() && Collections.disjoint(people, other.people);
    }

    boolean namesSomeoneMissingFrom(Facts other) {
        return !other.people.containsAll(people);
    }

    long sharedFacts(Facts source) {
        return people.stream().filter(source.people::contains).count() + dates.stream().filter(source::hasDate).count() + numbers.stream().filter(source.numbers::contains).count();
    }

    /**
     * Whether each date in this sentence is the date of the event it describes. That event is the sentence of the document that shares the most
     * words with it, and its date is its own or the last one before it, such as a "Date:" line.
     */
    boolean datesBelongTo(List<Facts> document) {
        if (dates.isEmpty()) return true;
        long best = document.stream().mapToLong(this::sharedWordsAndPeople).max().orElse(0);
        List<Facts> allowed = new ArrayList<>();
        Facts lastDated = null;
        for (Facts sentence : document) {
            if (!sentence.dates.isEmpty()) lastDated = sentence;
            long shared = sharedWordsAndPeople(sentence);
            if (shared == best && lastDated != null) allowed.add(lastDated);
            if (shared * 2 >= best && shared > 0 && !sentence.dates.isEmpty()) allowed.add(sentence);
        }
        return dates.stream().allMatch(date -> allowed.stream().anyMatch(sentence -> sentence.hasDate(date)));
    }

    private long sharedWordsAndPeople(Facts source) {
        return sharedWords(source) + people.stream().filter(source.people::contains).count();
    }

    private boolean hasDate(Date date) {
        return dates.stream().anyMatch(d -> d.day() == date.day() && d.month() == date.month()
                && (date.year() == null || date.year().equals(d.year()) || (d.year() == null && allNumbers.contains(date.year().toString()))));
    }

    /** Telugu words take different endings, so compare their beginnings. */
    private boolean hasStart(String word) {
        if (!word.matches(TELUGU + "+")) return false;
        String start = word.substring(0, Math.min(word.length(), Math.max(4, (int) Math.ceil(word.length() * 0.7))));
        return words.stream().anyMatch(w -> w.startsWith(start));
    }

    /** Matches names and borrowed words across the two scripts by their consonants, such as assistant and అసిస్టెంట్. */
    private boolean hasSound(String word) {
        String sound = sound(word);
        return sound.length() >= 3 ? sounds.stream().anyMatch(s -> s.startsWith(sound)) : sound.length() == 2 && sounds.contains(sound);
    }

    private void findNames(String text) {
        Matcher matcher = NAME.matcher(text);
        while (matcher.find()) {
            String word = matcher.group();
            boolean startsSentence = text.substring(0, matcher.start()).stripTrailing().matches("(?s)|.*[.!?:\"“(\\n]");
            if (!startsSentence && word.length() > 1 && !COMMON.contains(word.toLowerCase(Locale.ROOT)) && !word.toLowerCase(Locale.ROOT).matches(MONTH + "|witness(es)?|officers?|io|telugu|english"))
                names.add(word);
        }
    }

    private void addWord(String word) {
        int number = NUMBER_WORDS.indexOf(word);
        if (number >= 0) {
            numbers.add(String.valueOf(number + 2));
            return;
        }
        if (COMMON.contains(word) || word.length() < 2) return;
        words.add(normal(word));
        sounds.add(sound(word));
    }

    private void addDate(String day, int month, String year) {
        dates.add(new Date(Integer.parseInt(day), month, year == null ? null : Integer.valueOf(year)));
    }

    private static int month(String name) {
        for (int i = 0; i < MONTHS.size(); i++) if (name.matches(MONTHS.get(i))) return i + 1;
        throw new IllegalArgumentException(name);
    }

    private static String value(String number, String unit) {
        String plain = plain(number);
        if (unit == null || plain.contains(":")) return plain;
        long times = unit.startsWith("l") || unit.startsWith("ల") ? 100_000 : 10_000_000;
        try {
            return new BigDecimal(plain).multiply(BigDecimal.valueOf(times)).stripTrailingZeros().toPlainString();
        } catch (NumberFormatException e) {
            return plain;
        }
    }

    private static String plain(String number) {
        return number.replace(",", "").replaceFirst("^0+(?=\\d)", "");
    }

    private static String take(String text, Pattern pattern, java.util.function.Consumer<MatchResult> use) {
        return pattern.matcher(text).replaceAll(match -> {
            use.accept(match);
            return " ";
        });
    }

    static String normal(String word) {
        String stem = stem(word.toLowerCase(Locale.ROOT));
        return SAME.getOrDefault(stem, stem);
    }

    private static String stem(String word) {
        String s = word;
        if (!s.matches("[a-z]+")) return s;
        if (s.length() > 4 && s.endsWith("ies")) s = s.substring(0, s.length() - 3) + "y";
        else if (s.length() > 5 && s.endsWith("ing")) s = s.substring(0, s.length() - 3);
        else if (s.length() > 4 && s.endsWith("ed")) s = s.substring(0, s.length() - 2);
        else if (s.length() > 3 && s.endsWith("s") && !s.endsWith("ss")) s = s.substring(0, s.length() - 1);
        if (s.length() > 3 && s.endsWith("e")) s = s.substring(0, s.length() - 1);
        return s.length() > 3 && s.charAt(s.length() - 1) == s.charAt(s.length() - 2) ? s.substring(0, s.length() - 1) : s;
    }

    static String sound(String word) {
        String from = "కఖగఘచఛజఝటఠడఢతథదధనణపఫబభమంయరఱలళవశషసహ";
        String to = "kkggccjjttddttddnnppbbmnyrrllvsssh";
        StringBuilder sound = new StringBuilder();
        String w = word.toLowerCase(Locale.ROOT).replace("ph", "p").replace("ck", "k").replace("th", "t").replace("sh", "s").replace("ch", "\u0001")
                .replaceAll("c(?=[eiy])", "s").replace('c', 'k').replace('\u0001', 'c').replace('q', 'k').replace("x", "ks").replace('z', 's').replace('f', 'p').replace('w', 'v');
        char previous = 0;
        for (char c : w.toCharArray()) {
            int at = from.indexOf(c);
            char letter = at >= 0 ? to.charAt(at) : c;
            if (letter >= 'a' && letter <= 'z' && "aeiouyh".indexOf(letter) < 0 && c != previous) sound.append(letter);
            previous = c;
        }
        return sound.toString();
    }
}
