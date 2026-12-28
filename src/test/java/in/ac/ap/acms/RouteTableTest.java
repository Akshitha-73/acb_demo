package in.ac.ap.acms;

import in.ac.ap.acms.access.Needs;
import in.ac.ap.acms.login.Passwords;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** Tries every route in docs/route-access.md as every rank and signed out. */
class RouteTableTest extends ApiTest {
    private static final Map<String, String> USERS = Map.of("DG", "demo.dg", "ADG", "acb.kiran.002", "IG", "acb.ravi.003", "DIG", "acb.suresh.004", "SP", "demo.range.a",
            "ADDITIONAL_SP", "acb.vijay.006", "DSP", "acb.arun.007", "INSPECTOR", "demo.io1", "SUB_INSPECTOR", "acb.rajesh.009", "ADMINISTRATOR", "acb.harika.020");
    private static final Set<String> WORDS = Set.of("yes", "no", "cases", "assigned", "own unit", "own drafts", "system");
    private static final String PASSWORD = "Only-for-this-test-1";
    @Autowired
    Passwords passwords;
    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mapping;

    record Row(String method, String path, Map<String, String> access) {
        String route() {
            return method + " " + path;
        }
    }

    private static List<Row> table() throws Exception {
        List<Row> rows = new ArrayList<>();
        List<String> ranks = List.of();
        for (String line : Files.readAllLines(Path.of("docs/route-access.md"))) {
            List<String> cells = Arrays.stream(line.split("\\|")).map(String::strip).skip(1).toList();
            if (line.startsWith("| Route |")) ranks = cells.subList(1, cells.size());
            if (!line.startsWith("| `")) continue;
            String[] route = cells.getFirst().replace("`", "").split(" ");
            Map<String, String> access = new LinkedHashMap<>();
            for (int i = 0; i < ranks.size(); i++) access.put(ranks.get(i), cells.get(i + 1));
            rows.add(new Row(route[0], route[1], access));
        }
        return rows;
    }

    /** Refused means refused by rank. Anything else may still answer "bad request" or "not found", because the test sends an empty form and an unknown ID. */
    @TestFactory
    Stream<DynamicTest> everyRouteForEveryRank() throws Exception {
        passwords.set(userId("demo.io4"), PASSWORD, false);
        Map<String, Browser> browsers = new HashMap<>();
        for (var user : USERS.entrySet()) browsers.put(user.getKey(), signedInAs(user.getValue()));
        return table().stream().flatMap(row -> row.access().entrySet().stream().map(cell -> DynamicTest.dynamicTest(row.route() + " as " + cell.getKey() + ": " + cell.getValue(), () -> {
            assertThat(WORDS).contains(cell.getValue());
            boolean signedOut = cell.getKey().equals("Signed out");
            // Signing in and out changes the session, so those rows get a browser of their own.
            Browser browser = signedOut ? new Browser() : row.path().startsWith("/api/auth/") ? signedInAs(USERS.get(cell.getKey())) : browsers.get(cell.getKey());
            String body = row.method().equals("GET") || row.method().equals("DELETE") ? null : row.path().equals("/api/auth/demo-login") ? "{\"username\":\"demo.dg\"}" : "{}";
            int status = row.path().equals("/api/auth/login") ? browser.login("demo.io4", PASSWORD).statusCode()
                    : browser.send(row.method(), row.path().replaceAll("\\{\\w+}", UNKNOWN_ID), body).statusCode();
            if (cell.getValue().equals("no")) assertThat(status).isEqualTo(signedOut ? 401 : 403);
            else assertThat(status).isNotIn(401, 403).isLessThan(500);
        })));
    }

    @Test
    void theTableListsEveryRouteAndEveryRouteStatesItsRule() throws Exception {
        List<String> routes = new ArrayList<>(List.of("POST /api/auth/login", "POST /api/auth/logout")); // Spring Security answers these two
        mapping.getHandlerMethods().forEach((info, handler) -> {
            if (!handler.getBeanType().getPackageName().startsWith("in.ac.ap.acms")) return;
            assertThat(handler.hasMethodAnnotation(Needs.class)).as("@Needs on " + handler).isTrue();
            info.getMethodsCondition().getMethods().forEach(m -> info.getPatternValues().forEach(p -> routes.add(m + " " + p)));
        });
        assertThat(table().stream().map(Row::route)).doesNotHaveDuplicates().containsExactlyInAnyOrderElementsOf(routes);
        assertThat(table()).allSatisfy(row -> assertThat(row.access().keySet()).containsAll(USERS.keySet()).contains("Signed out"));
    }
}
