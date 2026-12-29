package in.ac.ap.acms;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

@TestPropertySource(properties = "acms.demo-login.enabled=false")
class DemoLoginOffTest extends ApiTest {
    @Test
    void nobodyCanSignInWithoutAPasswordWhenDemoLoginIsOff() throws Exception {
        Browser browser = new Browser();
        assertThat(browser.post("/api/auth/demo-login", "{\"username\":\"demo.dg\"}").statusCode()).isEqualTo(404);
        assertThat(browser.get("/api/auth/demo-users").statusCode()).isEqualTo(404);
        assertThat(browser.get("/api/documents").statusCode()).isEqualTo(401);
    }
}
