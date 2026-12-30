package in.ac.ap.acms;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** Every message and label has a code with wording in labels.js, so that Telugu can be added there later. */
class MessageCodesTest {
    private static final Path JAVA = Path.of("src/main/java"), STATIC = Path.of("src/main/resources/static");
    /** Older messages without a code, by file. Do not add to this: use Problem. */
    private static final Map<String, Integer> OLD_MESSAGES = Map.of("AcmsController", 2, "AdminController", 2, "AuthController", 2, "CurrentUser", 1, "RouteRules", 1,
            "PasswordController", 9, "IndexController", 1, "SearchController", 2);

    private static Map<String, String> javaFiles() throws IOException {
        Map<String, String> files = new TreeMap<>();
        try (Stream<Path> paths = Files.walk(JAVA)) {
            for (Path path : paths.filter(p -> p.toString().endsWith(".java")).toList()) files.put(path.getFileName().toString().replace(".java", ""), Files.readString(path));
        }
        return files;
    }

    private static Set<String> found(String text, String pattern) {
        Set<String> result = new TreeSet<>();
        Matcher matcher = Pattern.compile(pattern).matcher(text);
        while (matcher.find()) result.add(matcher.group(1));
        return result;
    }

    @Test
    void everyCodeFromTheServerHasALabel() throws IOException {
        String java = String.join("\n", javaFiles().values());
        Set<String> labels = found(Files.readString(STATIC.resolve("labels.js")), "'([^'\\n]+)': '");
        Set<String> messages = found(java, "new Problem\\([^\"]*\"([a-z_]+)\""), errors = found(java, "errors\\.put(?:IfAbsent)?\\(.*, \"([a-z_]+)\"\\);"), warnings = found(java, "warnings\\.add\\(\"([a-z_]+)\"\\)");
        messages.addAll(found(java, "Map\\.of\\(\"code\", \"([a-z_]+)\""));
        assertThat(messages).hasSizeGreaterThan(25).allSatisfy(code -> assertThat(labels).contains("message." + code));
        assertThat(errors).hasSizeGreaterThan(15).allSatisfy(code -> assertThat(labels).contains("error." + code));
        assertThat(warnings).isNotEmpty().allSatisfy(code -> assertThat(labels).contains("warning." + code));
    }

    @Test
    void everyLabelTheScreensUseExists() throws IOException {
        Set<String> labels = found(Files.readString(STATIC.resolve("labels.js")), "'([^'\\n]+)': '");
        for (String file : List.of("app", "registration", "workflow", "work", "closure", "bell", "evidence", "complaint", "admin", "session", "profile", "chat", "drafting", "stats", "summary", "agents", "rules"))
            assertThat(found(Files.readString(STATIC.resolve(file + ".js")), "\\bt\\('([^']+)'[,)]")).as(file).allSatisfy(key -> assertThat(labels).contains(key));
    }

    /** The whole app is in both languages: the same labels, with the same places for names and numbers. */
    @Test
    void everyLabelIsInTelugu() throws IOException {
        Map<String, String> english = labels("labels.js"), telugu = labels("telugu.js");
        assertThat(english).hasSizeGreaterThan(1100);
        assertThat(telugu.keySet()).containsAll(english.keySet());
        english.forEach((key, text) -> assertThat(places(telugu.get(key))).as(key).isEqualTo(places(text)));
        String all = "";
        for (String file : List.of("app", "stats", "agents", "rules", "summary", "chat", "admin", "registration", "workflow", "evidence", "work", "closure", "drafting", "bell", "complaint", "session", "profile"))
            all += Files.readString(STATIC.resolve(file + ".js"));
        assertThat(found(all, "\\b(?:t|say)\\('([^']+)'[,)]")).hasSizeGreaterThan(400).allSatisfy(key -> assertThat(english).containsKey(key));
        String login = Files.readString(STATIC.resolve("login.js")), page = Files.readString(STATIC.resolve("login.html"));
        assertThat(found(page, "data-text=\"([^\"]+)\"")).hasSizeGreaterThan(15).allSatisfy(key -> assertThat(login.split("'" + java.util.regex.Pattern.quote(key) + "': '", -1).length).as(key).isEqualTo(3));
    }

    private static Map<String, String> labels(String file) throws IOException {
        Map<String, String> result = new TreeMap<>();
        Matcher matcher = Pattern.compile("'([^'\n]+)': '((?:[^'\\\\\n]|\\\\.)*)'").matcher(Files.readString(STATIC.resolve(file)));
        while (matcher.find()) result.put(matcher.group(1), matcher.group(2));
        return result;
    }

    private static List<String> places(String text) {
        return Pattern.compile("\\{\\w+}").matcher(text).results().map(java.util.regex.MatchResult::group).sorted().toList();
    }

    /** Inside a form the browser finds a control before a function of the same name, so saving would fail without a message. */
    @Test
    void noControlHidesTheFunctionThatSavesItsForm() throws IOException {
        int forms = 0;
        for (String file : List.of("registration", "workflow", "complaint", "chat", "drafting", "agents", "rules")) {
            Matcher form = Pattern.compile("<form.*?</form>", Pattern.DOTALL).matcher(Files.readString(STATIC.resolve(file + ".js")));
            while (form.find()) {
                forms++;
                assertThat(found(form.group(), "\\b(?:id|name)=\"(\\w+)\"")).as(file).doesNotContainAnyElementsOf(found(form.group(), "\\b(\\w+)\\("));
            }
        }
        assertThat(forms).isGreaterThanOrEqualTo(4);
    }

    @Test
    void newMessagesHaveACode() throws IOException {
        javaFiles().forEach((file, text) -> assertThat(text.split("new ResponseStatusException\\(", -1).length - 1).as(file + ".java: use Problem for a new message").isLessThanOrEqualTo(OLD_MESSAGES.getOrDefault(file, 0)));
    }
}
