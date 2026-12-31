package in.ac.ap.acms;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/** The API documentation lists every route with the ranks that the route table has, and the manual has a part for everybody. */
class ApiDocsTest extends ApiTest {
    private static final Path STATIC = Path.of("src/main/resources/static");
    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mapping;

    @Test
    void everyRouteIsListedWithTheRightRanks() throws Exception {
        String body = signedInAs("acb.harika.020").get("/api/routes").body();
        List<Map<String, Object>> routes = JsonPath.read(body, "$.routes");
        Map<String, Set<String>> table = new TreeMap<>(), listed = new TreeMap<>();
        List<String> ranks = List.of();
        for (String line : Files.readAllLines(Path.of("docs/route-access.md"))) {
            List<String> cells = Arrays.stream(line.split("\\|")).map(String::strip).skip(1).toList();
            if (line.startsWith("| Route |")) ranks = cells.subList(1, cells.size());
            if (!line.startsWith("| `")) continue;
            Set<String> allowed = new TreeSet<>();
            for (int i = 0; i < ranks.size(); i++) if (!cells.get(i + 1).equals("no") && !ranks.get(i).equalsIgnoreCase("Signed out")) allowed.add(ranks.get(i));
            table.put(cells.getFirst().replace("`", ""), allowed);
        }
        Set<String> everybody = new TreeSet<>(ranks);
        everybody.removeIf(r -> r.equalsIgnoreCase("Signed out"));
        for (Map<String, Object> r : routes) {
            assertThat(r.get("about").toString()).isNotBlank();
            String needs = r.get("needs").toString();
            assertThat(needs).isNotBlank();
            listed.put(r.get("method") + " " + r.get("path"), needs.equals("nothing") || needs.equals("sign-in") ? everybody : new TreeSet<>((List<String>) r.get("ranks")));
        }
        assertThat(listed.keySet()).isEqualTo(table.keySet());
        assertThat(listed).allSatisfy((route, who) -> assertThat(who).as(route).isEqualTo(table.get(route)));
        assertThat(mapping.getHandlerMethods().keySet().stream().flatMap(i -> i.getPatternValues().stream()).filter(p -> p.startsWith("/api/")).distinct().toList()).allSatisfy(p -> assertThat(listed.keySet()).anyMatch(r -> r.endsWith(" " + p)));
    }

    @Test
    void theOpenApiFileHasEveryPathAndItsValues() throws Exception {
        String file = signedInAs("acb.harika.020").get("/api/routes/openapi").body();
        assertThat((String) JsonPath.read(file, "$.openapi")).isEqualTo("3.1.0");
        Map<String, Map<String, Object>> paths = JsonPath.read(file, "$.paths");
        Set<String> ids = new HashSet<>();
        paths.forEach((path, methods) -> methods.forEach((method, one) -> {
            String text = one.toString();
            assertThat(ids.add(((Map<?, ?>) one).get("operationId").toString())).as(path).isTrue();
            Matcher value = Pattern.compile("\\{(\\w+)}").matcher(path);
            while (value.find()) assertThat(text).as(method + " " + path).contains(value.group(1));
        }));
        assertThat((Object) JsonPath.read(file, "$.paths['/api/migration'].post.requestBody.content['multipart/form-data']")).isNotNull();
        assertThat((String) JsonPath.read(file, "$.components.securitySchemes.session.name")).isEqualTo("JSESSIONID");
    }

    @Test
    void onlyAnAdministratorReadsIt() throws Exception {
        for (String login : List.of("demo.dg", "acb.arun.007", "demo.io1")) assertThat(signedInAs(login).get("/api/routes").statusCode()).as(login).isEqualTo(403);
    }

    @Test
    void theManualIsCompleteForAllFourUsersAndNeedsSignIn() throws Exception {
        String manual = Files.readString(STATIC.resolve("manual/manual.html"));
        for (String who : List.of("inspector", "dsp", "dg", "administrator")) {
            assertThat(manual).contains(who);
            assertThat(STATIC.resolve("manual/acms-manual-" + who + ".pdf")).isNotEmptyFile();
        }
        Matcher image = Pattern.compile("src=\"/(manual/img/[^\"]+)\"").matcher(manual);
        int images = 0;
        for (; image.find(); images++) assertThat(STATIC.resolve(image.group(1))).isNotEmptyFile();
        assertThat(images).isGreaterThan(8);
        Matcher user = Pattern.compile("data-for=\"([^\"]*)\"").matcher(manual);
        while (user.find()) assertThat(List.of("inspector", "dsp", "dg", "administrator")).containsAll(List.of(user.group(1).split(" ")));
        assertThat(new Browser().get("/manual/manual.html").body()).doesNotContain("What is on the screen");
        assertThat(signedInAs("demo.io1").get("/manual/manual.html").body()).contains("What is on the screen");
    }
}
