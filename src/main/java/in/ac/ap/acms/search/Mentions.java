package in.ac.ap.acms.search;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Finds names, dates, amounts and case numbers in a text that a person may have typed, to compare them with the case. */
public final class Mentions {
    public enum Kind { NAME, DATE, AMOUNT, CASE_NUMBER }

    public record Mention(Kind kind, String text) {
    }

    private static final String MONTH = "(?:Jan(?:uary)?|Feb(?:ruary)?|Mar(?:ch)?|Apr(?:il)?|May|June?|July?|Aug(?:ust)?|Sep(?:t(?:ember)?)?|Oct(?:ober)?|Nov(?:ember)?|Dec(?:ember)?)";
    private static final Pattern CASE_NUMBER = Pattern.compile("(?i)\\b(?:ACB/\\d{4}/\\d+|ACB-\\d{4}-[0-9A-F]{8}|DEMO-\\d+)\\b");
    private static final Pattern DATE = Pattern.compile("(?i)\\b(?:\\d{4}-\\d{1,2}-\\d{1,2}|\\d{1,2}[/.-]\\d{1,2}[/.-]\\d{4}|\\d{1,2}(?:st|nd|rd|th)?\\s+(?:of\\s+)?" + MONTH + "(?:,?\\s+\\d{4})?|" + MONTH + "\\s+\\d{1,2}(?:st|nd|rd|th)?(?!\\d)(?:,?\\s+\\d{4})?)(?![\\p{L}\\d])");
    private static final Pattern AMOUNT = Pattern.compile("(?i)(?:₹|\\bRs\\.?|\\bINR|\\brupees?)\\s*\\d+(?:,\\d+)*(?:\\.\\d+)?(?:\\s*(?:lakhs?|crores?))?|\\b\\d[\\d,]*(?:\\.\\d+)?\\s*(?:lakhs?|crores?|rupees)(?:\\s+rupees)?\\b");
    /** Two or more words with a capital letter, or one after a title. */
    private static final Pattern NAME = Pattern.compile("(?:\\b(?:Sri|Smt|Shri|Mr|Mrs|Ms|Dr|Kum)\\.?\\s+)?\\p{Lu}[\\p{L}'’]*\\.?(?:[ \\t]+\\p{Lu}[\\p{L}'’]*\\.?)*");

    private Mentions() {
    }

    /** Case numbers, dates and amounts, in the order of the text. */
    public static List<Mention> facts(String text) {
        List<Mention> found = new ArrayList<>();
        String rest = take(text, CASE_NUMBER, Kind.CASE_NUMBER, found);
        rest = take(rest, DATE, Kind.DATE, found);
        take(rest, AMOUNT, Kind.AMOUNT, found);
        return found;
    }

    /** Groups of words with a capital letter. A full stop ends a group, except after one letter or a title. */
    public static List<String> capitalised(String text) {
        List<String> found = new ArrayList<>();
        Matcher matcher = NAME.matcher(text);
        while (matcher.find()) found.add(matcher.group().replaceAll("(?<=\\p{L}{2})\\.(?=\\s|$)", "").strip());
        return found;
    }

    /** Whether the mention is in the source, however it is written: 1 December 2026 or 01/12/2026, Rs 5,000 or 5000 rupees. */
    public static boolean isIn(Mention mention, String source) {
        return new Facts(mention.text()).hardFactsAreIn(new Facts(source));
    }

    public static boolean sameAmount(String text, java.math.BigDecimal amount) {
        return new Facts(text).hardFactsAreIn(new Facts("Rs " + amount.stripTrailingZeros().toPlainString()));
    }

    /** Lower case letters, vowel signs and digits, with single spaces. Hidden characters are removed, so they cannot split a name. */
    private static final Pattern RUPEES = Pattern.compile("(?i)(?:₹|\\bRs\\b\\.?|\\bINR\\b)\\s*(\\d+(?:,\\d+)*)|(?<![\\d.,₹])(\\d+(?:,\\d+)*)\\s*rupees?\\b");

    /** Amounts as they are written in India: ₹1,50,000 for Rs 150000, 1,50,000 rupees and INR 150,000. */
    public static String rupees(String text) {
        return RUPEES.matcher(text).replaceAll(m -> Matcher.quoteReplacement("₹" + indian((m.group(1) == null ? m.group(2) : m.group(1)).replace(",", ""))));
    }

    /** The last three digits, then groups of two. */
    public static String indian(String digits) {
        int end = digits.length() - 3;
        return end <= 0 ? digits : digits.substring(0, end).replaceAll("(?<=\\d)(?=(\\d\\d)+$)", ",") + "," + digits.substring(end);
    }

    public static String normal(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFKC).replaceAll("\\p{Cf}", "").toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{M}\\p{Nd}]+", " ").strip();
    }

    /** Whether a name in one script appears in a text in the other, such as Suresh and సురేష్. All of its words must be there. */
    public static boolean soundsIn(String name, String text) {
        List<String> words = Arrays.stream(normal(name).split(" ")).map(Mentions::voice).filter(w -> w.length() >= 2).toList(), other = otherScript(name, text);
        // One short sound such as "kr" fits too many words.
        return (words.size() > 1 || !words.isEmpty() && words.getFirst().length() >= 4) && words.stream().allMatch(w -> other.stream().anyMatch(o -> hasEnding(o, w)));
    }

    /** The same for one word of a name. */
    public static boolean wordSoundsIn(String word, String text) {
        String voice = voice(word);
        return voice.length() >= 4 && otherScript(word, text).stream().anyMatch(o -> hasEnding(o, voice));
    }

    /** Telugu adds endings such as గారు to a name. */
    private static boolean hasEnding(String word, String name) {
        return word.startsWith(name) && word.length() <= name.length() + 2;
    }

    private static List<String> otherScript(String name, String text) {
        boolean telugu = isTelugu(name);
        return Arrays.stream(normal(text).split(" ")).filter(w -> isTelugu(w) != telugu).map(Mentions::voice).toList();
    }

    /** The consonants. వెంకట is written with an m that sounds like the n of Venkata, and double letters are often written once. */
    private static String voice(String word) {
        return Facts.sound(word).replace('m', 'n').replaceAll("(.)\\1+", "$1");
    }

    public static boolean isTelugu(String text) {
        return text.codePoints().anyMatch(c -> c >= 0x0C00 && c <= 0x0C7F);
    }

    private static String take(String text, Pattern pattern, Kind kind, List<Mention> found) {
        return pattern.matcher(text).replaceAll(m -> {
            found.add(new Mention(kind, m.group().strip()));
            return " ";
        });
    }
}
