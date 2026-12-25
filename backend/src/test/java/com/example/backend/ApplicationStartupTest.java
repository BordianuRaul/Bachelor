package com.example.backend;

import com.example.backend.model.User;
import com.example.backend.service.UserService;
import com.example.backend.utils.JwtUtils;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Date;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Starts the whole application on in-memory H2 and pins what it does today, including behaviour that is odd.
 * It covers startup, security and JSON only. H2 is not MariaDB, so repository and schema tests don't belong here.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
// Boot loads this file anyway, but naming it here makes it win over environment variables and profile files too.
@TestPropertySource("classpath:config/application.properties")
class ApplicationStartupTest {

    private static final String PASSWORD = "correct-password";
    private static final long ONE_HOUR = 3_600_000;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private UserService userService;

    @Value("${local.server.port}")
    private int port;

    @Value("${jwt.secret}")
    private String secret;

    private String email;

    @BeforeEach
    void registerUser() throws Exception {
        email = UUID.randomUUID() + "@example.com";
        register(email).andExpect(status().isCreated());
    }

    /**
     * Flyway creates its history table at startup even without any migration. If Boot stops auto-configuring
     * Flyway (Boot 4 does when only flyway-core is on the classpath), the app still starts but the table is missing.
     */
    @Test
    void startup_FlywayRuns() {
        Integer historyTables = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM information_schema.tables WHERE LOWER(table_name) = 'flyway_schema_history'",
                Integer.class);

        assertEquals(1, historyTables);
    }

    /** Boot adds a default user and logs its generated password unless something stops it. */
    @Test
    void startup_NoDefaultUser() {
        assertEquals(0, context.getBeanNamesForType(UserDetailsService.class).length);
    }

    @Test
    void register_NewUser_ReturnsCreated() throws Exception {
        register(UUID.randomUUID() + "@example.com")
                .andExpect(status().isCreated())
                .andExpect(content().string("User registered successfully."));
    }

    @Test
    void register_ExistingEmail_ReturnsConflict() throws Exception {
        register(email)
                .andExpect(status().isConflict())
                .andExpect(content().string("User already exists."));
    }

    @Test
    void login_CorrectPassword_ReturnsUserAndUsableToken() throws Exception {
        String body = login(email, PASSWORD)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Login successful."))
                .andExpect(jsonPath("$.user.id").isString())
                .andExpect(jsonPath("$.user.firstName").value("Ana"))
                .andExpect(jsonPath("$.user.lastName").value("Pop"))
                .andExpect(jsonPath("$.user.email").value(email))
                .andExpect(jsonPath("$.user.habitNames").isArray())
                // Odd: the response contains the BCrypt hash. Change this line once the API stops returning it.
                .andExpect(jsonPath("$.user.password").value(startsWith("$2a$")))
                .andReturn().getResponse().getContentAsString();

        expectAccepted(JsonPath.read(body, "$.token"));
    }

    @Test
    void login_WrongPassword_ReturnsEmptyUnauthorized() throws Exception {
        login(email, "wrong-password")
                .andExpect(status().isUnauthorized())
                .andExpect(content().string(""));
    }

    @Test
    void login_UnknownEmail_ReturnsEmptyNotFound() throws Exception {
        login("nobody@example.com", PASSWORD)
                .andExpect(status().isNotFound())
                .andExpect(content().string(""));
    }

    // These tests call the real server, because MockMvc doesn't forward an escaped exception to /error.
    // Odd: a missing token and every kind of bad token give 403 with an empty body, not 401.

    @Test
    void request_ValidToken_IsAccepted() throws Exception {
        assertEquals(200, validateTokenOverHttp(token(secret, ONE_HOUR)).statusCode());
    }

    @Test
    void request_MissingToken_ReturnsEmptyForbidden() throws Exception {
        expectEmptyForbidden(null);
    }

    @Test
    void request_MalformedToken_ReturnsEmptyForbidden() throws Exception {
        expectEmptyForbidden("not-a-jwt");
    }

    @Test
    void request_ExpiredToken_ReturnsEmptyForbidden() throws Exception {
        expectEmptyForbidden(token(secret, -ONE_HOUR));
    }

    @Test
    void request_TokenSignedWithAnotherKey_ReturnsEmptyForbidden() throws Exception {
        expectEmptyForbidden(token("another-dummy-secret-of-enough-length", ONE_HOUR));
    }

    /** The client sends Dart's DateTime.toIso8601String(), a date with a time, into a LocalDate field. */
    @Test
    void bulkUsage_ClientDateFormat_StoresTheUsage() throws Exception {
        String bearer = "Bearer " + token(secret, ONE_HOUR);
        String hours = "0,60" + ",0".repeat(22);

        mockMvc.perform(put("/api/appUsage/bulk")
                        .header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                [{"name":"Chrome","packageName":"com.android.chrome","category":"Browser",
                                  "date":"2026-12-25T00:00:00.000","hourlyUsageInSeconds":[%s]}]
                                """.formatted(hours)))
                .andExpect(status().isAccepted())
                .andExpect(content().string("Application usage info updated successfully."));

        List<Object> storedRow = List.copyOf(jdbcTemplate.queryForMap("""
                SELECT a.name, a.package_name, a.category, h.date, h.hour, h.seconds_spent
                FROM application_hourly_usages h
                JOIN applications a ON a.id = h.application_id
                JOIN users u ON u.id = h.user_id
                WHERE u.email = ?
                """, email).values());
        assertEquals(List.of("Chrome", "com.android.chrome", "Browser", Date.valueOf("2026-12-25"), 1, 60), storedRow);

        mockMvc.perform(get("/api/appUsage/lastUpdate").header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(content().string("2026-12-25"));
    }

    private ResultActions register(String newEmail) throws Exception {
        return mockMvc.perform(post("/api/users/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"firstName":"Ana","lastName":"Pop","email":"%s","password":"%s"}
                        """.formatted(newEmail, PASSWORD)));
    }

    private ResultActions login(String loginEmail, String password) throws Exception {
        return mockMvc.perform(post("/api/users/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"email":"%s","password":"%s"}
                        """.formatted(loginEmail, password)));
    }

    private void expectAccepted(String token) throws Exception {
        mockMvc.perform(get("/api/users/validateToken").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Token is valid."))
                .andExpect(jsonPath("$.user.email").value(email))
                .andExpect(jsonPath("$.token").value(token));
    }

    private void expectEmptyForbidden(String token) throws Exception {
        HttpResponse<String> response = validateTokenOverHttp(token);

        assertEquals(403, response.statusCode());
        assertEquals("", response.body());
    }

    private HttpResponse<String> validateTokenOverHttp(String token) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(
                URI.create("http://localhost:" + port + "/api/users/validateToken")).timeout(Duration.ofSeconds(30));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    /** A token for the registered user, built by the app's own code with the given key and lifetime. */
    private String token(String signingSecret, long lifetimeMillis) {
        JwtUtils jwtUtils = new JwtUtils();
        ReflectionTestUtils.setField(jwtUtils, "secret", signingSecret);
        ReflectionTestUtils.setField(jwtUtils, "expiration", lifetimeMillis);
        jwtUtils.init();
        User user = userService.findUserByEmail(email).orElseThrow();
        return jwtUtils.generateToken(user);
    }
}
