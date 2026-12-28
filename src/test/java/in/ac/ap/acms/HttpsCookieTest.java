package in.ac.ap.acms;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.assertj.core.api.Assertions.assertThat;

/** Behind an HTTPS proxy, as in production: SERVER_FORWARD_HEADERS_STRATEGY=native. */
@TestPropertySource(properties = "server.forward-headers-strategy=native")
class HttpsCookieTest extends ApiTest {
    @Test
    void cookiesAreSecureOverHttps() throws Exception {
        Browser browser = new Browser();
        String token = browser.csrfToken();
        HttpResponse<String> login = java.net.http.HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/auth/demo-login"))
                .header("Content-Type", "application/json").header("X-Forwarded-Proto", "https").header("Cookie", "XSRF-TOKEN=" + token).header("X-XSRF-TOKEN", token)
                .POST(HttpRequest.BodyPublishers.ofString("{\"username\":\"demo.dg\"}")).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(login.statusCode()).isEqualTo(200);
        assertThat(login.headers().allValues("Set-Cookie")).isNotEmpty().allSatisfy(cookie -> assertThat(cookie).contains("Secure"));
        assertThat(login.headers().allValues("Set-Cookie")).anyMatch(cookie -> cookie.startsWith("JSESSIONID"));
    }
}
