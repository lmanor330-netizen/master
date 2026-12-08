package com.fleetpro.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * The real browser flow over HTTP (no MockMvc shortcuts): CSRF cookie, sign-in with the
 * X-XSRF-TOKEN header, session cookie attributes, an authenticated call, and sign-out.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "fleetpro.security.username=browser-admin",
        "fleetpro.security.password=browser-admin-password"
})
class BrowserFlowHttpTest {

    @LocalServerPort
    private int port;

    private final CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
    private final HttpClient http = HttpClient.newBuilder().cookieHandler(cookies)
            .proxy(HttpClient.Builder.NO_PROXY).followRedirects(HttpClient.Redirect.NEVER).build();

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }

    private String xsrf() {
        return cookies.getCookieStore().getCookies().stream().filter(c -> c.getName().equals("XSRF-TOKEN"))
                .map(HttpCookie::getValue).findFirst().orElse(null);
    }

    private HttpResponse<String> login(String password, boolean withHeader) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(uri("/api/auth/login"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("username=browser-admin&password=" + password));
        if (withHeader) {
            b.header("X-XSRF-TOKEN", xsrf());
        }
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void fullSignInFlowWithCsrfCookie() throws Exception {
        HttpResponse<String> csrf = http.send(HttpRequest.newBuilder(uri("/api/auth/csrf")).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(csrf.statusCode()).isEqualTo(200);
        assertThat(csrf.body()).contains("X-XSRF-TOKEN");
        assertThat(xsrf()).isNotBlank();
        assertThat(csrf.headers().allValues("Set-Cookie")).anyMatch(c -> c.startsWith("XSRF-TOKEN=") && !c.contains("HttpOnly"));

        assertThat(login("browser-admin-password", false).statusCode()).isEqualTo(403); // header missing

        HttpResponse<String> ok = login("browser-admin-password", true);
        assertThat(ok.statusCode()).isEqualTo(200);
        assertThat(ok.body()).contains("\"username\":\"browser-admin\"").doesNotContain("password");
        assertThat(ok.headers().allValues("Set-Cookie"))
                .anyMatch(c -> c.startsWith("JSESSIONID=") && c.contains("HttpOnly") && c.contains("SameSite=Lax"));

        HttpResponse<String> me = http.send(HttpRequest.newBuilder(uri("/api/auth/me")).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(me.statusCode()).isEqualTo(200);

        // The token rotates on sign-in; a fresh one is fetched exactly as the browser does.
        http.send(HttpRequest.newBuilder(uri("/api/auth/csrf")).build(), HttpResponse.BodyHandlers.ofString());
        HttpResponse<String> logout = http.send(HttpRequest.newBuilder(uri("/api/auth/logout"))
                .header("X-XSRF-TOKEN", xsrf()).POST(HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(logout.statusCode()).isEqualTo(204);
        HttpResponse<String> after = http.send(HttpRequest.newBuilder(uri("/api/auth/me")).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(after.statusCode()).isEqualTo(401);
    }

    @Test
    void secureCookieBehindHttpsProxy() throws Exception {
        // Render terminates TLS and forwards X-Forwarded-Proto; the session cookie must then be Secure and HSTS sent.
        http.send(HttpRequest.newBuilder(uri("/api/auth/csrf")).build(), HttpResponse.BodyHandlers.ofString());
        HttpResponse<String> ok = http.send(HttpRequest.newBuilder(uri("/api/auth/login"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("X-Forwarded-Proto", "https")
                .header("X-XSRF-TOKEN", xsrf())
                .POST(HttpRequest.BodyPublishers.ofString("username=browser-admin&password=browser-admin-password")).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(ok.statusCode()).isEqualTo(200);
        assertThat(ok.headers().allValues("Set-Cookie")).anyMatch(c -> c.startsWith("JSESSIONID=") && c.contains("Secure"));
        assertThat(ok.headers().firstValue("Strict-Transport-Security")).isPresent();
    }
}
