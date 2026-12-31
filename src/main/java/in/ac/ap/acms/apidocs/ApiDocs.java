package in.ac.ap.acms.apidocs;

import in.ac.ap.acms.access.Needs;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.DefaultParameterNameDiscoverer;
import org.springframework.core.MethodParameter;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** The API documentation, for administrators. Routes, values and ranks are read from the running app, The descriptions are written by hand, and the ranks of three routes that check more than @Needs, in api-routes.txt. */
@RestController
class ApiDocs {
    /** needs: as in @Needs. ranks: who may use it, in order of rank. */
    record Route(String group, String method, String path, String about, String needs, List<String> ranks, List<Value> values, String body) {
    }

    record Value(String name, String in, boolean required) {
    }

    private final RequestMappingHandlerMapping mapping;
    private final NamedParameterJdbcTemplate jdbc;

    ApiDocs(@Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping mapping, NamedParameterJdbcTemplate jdbc) {
        this.mapping = mapping;
        this.jdbc = jdbc;
    }

    @GetMapping("/api/routes")
    @Needs("configuration:update")
    public Map<String, Object> list() throws IOException {
        Map<String, String> names = new LinkedHashMap<>();
        jdbc.query("select code, name from iam.roles where is_active order by code", r -> { names.put(r.getString(1), r.getString(2)); });
        return Map.of("routes", routes(), "ranks", names);
    }

    private List<Route> routes() throws IOException {
        Map<String, Set<String>> holders = new HashMap<>();
        jdbc.query("select p.resource || ':' || p.action, r.code from iam.roles r join iam.role_permissions rp using (role_id) join iam.permissions p using (permission_id) where r.is_active", r -> {
            holders.computeIfAbsent(r.getString(1), k -> new HashSet<>()).add(r.getString(2));
        });
        // These four are rules of the code and not of the permission table: see CaseAccess.
        holders.put(Needs.DIRECTOR, Set.of("DG"));
        holders.put(Needs.OWN_AGENT, Set.of("DG", "DSP", "INSPECTOR"));
        holders.put(Needs.REGISTRAR, Set.of("SP", "ADDITIONAL_SP", "DSP", "INSPECTOR"));
        Map<String, HandlerMethod> found = new HashMap<>();
        mapping.getHandlerMethods().forEach((info, handler) -> info.getPatternValues().forEach(path -> info.getMethodsCondition().getMethods().forEach(method -> found.put(method + " " + path, handler))));

        List<Route> routes = new ArrayList<>();
        String group = "";
        for (String line : new ClassPathResource("api-routes.txt").getContentAsString(StandardCharsets.UTF_8).lines().toList()) {
            if (line.startsWith("# ")) group = line.substring(2);
            String[] parts = line.split("\\|");
            HandlerMethod handler = found.get(parts[0]);
            if (parts.length < 2) continue;
            if (handler == null) {
                // Signing in and out is done by Spring Security: see SecurityConfig.
                List<Value> sent = parts[0].endsWith("/login") ? List.of(new Value("username", "form", true), new Value("password", "form", true)) : List.of();
                routes.add(new Route(group, "POST", parts[0].substring(5), parts[1], Needs.NOTHING, List.of(), sent, sent.isEmpty() ? null : "form"));
                continue;
            }
            Needs needs = handler.getMethodAnnotation(Needs.class);
            String need = needs == null ? "" : needs.value();
            // A third part names the ranks of a route that checks them once more in its own code.
            Collection<String> ranks = parts.length > 2 ? List.of(parts[2].split(" ")) : holders.getOrDefault(need, Set.of());
            List<Value> values = new ArrayList<>();
            String body = null;
            for (MethodParameter p : handler.getMethodParameters()) {
                p.initParameterNameDiscovery(new DefaultParameterNameDiscoverer());
                PathVariable path = p.getParameterAnnotation(PathVariable.class);
                RequestParam query = p.getParameterAnnotation(RequestParam.class);
                if (path != null) values.add(new Value(path.value().isEmpty() ? p.getParameterName() : path.value(), "path", true));
                else if (MultipartFile.class.isAssignableFrom(p.nestedIfOptional().getNestedParameterType())) body = "file";
                else if (query != null) values.add(new Value(query.value().isEmpty() ? p.getParameterName() : query.value(), "query", query.required() && query.defaultValue().equals(ValueConstants.DEFAULT_NONE)));
                else if (p.hasParameterAnnotation(RequestBody.class)) body = "json";
            }
            if (body != null && body.equals("file")) values = values.stream().map(v -> v.in().equals("query") ? new Value(v.name(), "form", v.required()) : v).toList();
            routes.add(new Route(group, parts[0].split(" ")[0], parts[0].split(" ")[1], parts[1], need, ranks.stream().sorted().toList(), values, body));
        }
        return routes;
    }

    /** OpenAPI 3.1, for programs that read it. What a route sends back is not described in detail. */
    @GetMapping("/api/routes/openapi")
    @Needs("configuration:update")
    public ResponseEntity<Map<String, Object>> openApi() throws IOException {
        Map<String, Map<String, Object>> paths = new LinkedHashMap<>();
        for (Route r : routes()) {
            Map<String, Object> one = new LinkedHashMap<>();
            one.put("tags", List.of(r.group()));
            one.put("summary", r.about());
            one.put("description", "Needs: " + r.needs() + (r.ranks().isEmpty() ? "" : ". Ranks: " + String.join(", ", r.ranks())));
            one.put("operationId", r.method().toLowerCase(Locale.ROOT) + r.path().replaceAll("[^A-Za-z0-9]+", "_"));
            one.put("security", r.needs().equals(Needs.NOTHING) ? List.of() : List.of(Map.of("session", List.of())));
            List<Map<String, Object>> values = r.values().stream().filter(v -> !v.in().equals("form")).<Map<String, Object>>map(v -> Map.of("name", v.name(), "in", v.in(), "required", v.required(), "schema", Map.of("type", "string"))).toList();
            if (!values.isEmpty()) one.put("parameters", values);
            if ("json".equals(r.body())) one.put("requestBody", Map.of("content", Map.of("application/json", Map.of("schema", Map.of()))));
            if ("file".equals(r.body()) || "form".equals(r.body())) {
                Map<String, Object> parts = new LinkedHashMap<>();
                if (r.body().equals("file")) parts.put("file", Map.of("type", "string", "format", "binary"));
                r.values().stream().filter(v -> v.in().equals("form")).forEach(v -> parts.put(v.name(), Map.of("type", "string")));
                one.put("requestBody", Map.of("content", Map.of(r.body().equals("file") ? "multipart/form-data" : "application/x-www-form-urlencoded", Map.of("schema", Map.of("type", "object", "properties", parts)))));
            }
            one.put("responses", r.needs().equals(Needs.NOTHING) ? Map.of("200", Map.of("description", "Done")) : Map.of("200", Map.of("description", "Done"), "401", Map.of("description", "Not signed in"), "403", Map.of("description", "Not allowed for this rank")));
            paths.computeIfAbsent(r.path(), k -> new LinkedHashMap<>()).put(r.method().toLowerCase(Locale.ROOT), one);
        }
        Map<String, Object> file = new LinkedHashMap<>();
        file.put("openapi", "3.1.0");
        file.put("info", Map.of("title", "ACMS API", "version", "1", "description", "Sign in first. Every change also needs the header X-XSRF-TOKEN with the value of the cookie XSRF-TOKEN. An error has a status, a code and a message."));
        file.put("paths", paths);
        file.put("components", Map.of("securitySchemes", Map.of("session", Map.of("type", "apiKey", "in", "cookie", "name", "JSESSIONID"))));
        return ResponseEntity.ok().header("Content-Disposition", "attachment; filename=\"acms-openapi.json\"").body(file);
    }
}
