package com.circleup.groups;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

@SpringBootTest
@AutoConfigureMockMvc
class GroupApiTest {
    private static final String KEY = "group-tests-internal-key-not-in-production";
    private static final UUID OWNER = UUID.randomUUID();
    private static final UUID MEMBER = UUID.randomUUID();
    private static final UUID OUTSIDER = UUID.randomUUID();
    private static final UUID MINOR = UUID.randomUUID();
    private static final UUID SUSPENDED = UUID.randomUUID();
    private static final String EPOCH = UUID.randomUUID().toString();
    private static final AtomicInteger MAX_SIZE = new AtomicInteger(3);
    private static final AtomicBoolean POLICY_READY = new AtomicBoolean(true);
    private static final HttpServer dependencies = startDependencies();

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry p) {
        p.add("spring.datasource.url", () -> "jdbc:h2:mem:groups_test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE");
        p.add("spring.datasource.username", () -> "sa");
        p.add("spring.datasource.password", () -> "");
        p.add("group.internal-api-key", () -> KEY);
        p.add("group.dependency-timeout", () -> "PT20S");
        p.add("logging.level.com.circleup.groups.Dependencies", () -> "DEBUG");
        p.add("group.policy-url", () -> "http://127.0.0.1:" + dependencies.getAddress().getPort());
        p.add("group.identity-url", () -> "http://127.0.0.1:" + dependencies.getAddress().getPort());
    }

    @BeforeEach
    void resetPolicy() {
        MAX_SIZE.set(3);
        POLICY_READY.set(true);
    }

    @AfterAll
    static void stopDependencies() {
        dependencies.stop(0);
    }

    @Test
    void groupLifecycleRotatesMembershipIdAndRejectsNonOwner() throws Exception {
        UUID group = createGroup();
        mvc.perform(get("/api/v1/groups/" + group).with(actor(MEMBER))).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/groups/" + group).with(actor(OWNER)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.forming").value(true));
        String invite = invite(group);
        String spare = invite(group);
        String first = accept(invite, MEMBER).get("membershipId").asText();
        mvc.perform(get("/api/v1/groups/" + group).with(actor(MEMBER)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.forming").value(false));
        assertThat(accept(invite, MEMBER).get("membershipId").asText()).isEqualTo(first);

        mvc.perform(get("/internal/groups/" + group + "/memberships/" + MEMBER)).andExpect(status().isUnauthorized());
        mvc.perform(get("/internal/groups/" + group + "/memberships/" + MEMBER).header("X-Internal-Key", KEY))
            .andExpect(status().isOk()).andExpect(jsonPath("$.membershipId").value(first));
        mvc.perform(get("/internal/groups/" + group + "/memberships").header("X-Internal-Key", KEY))
            .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2));
        mvc.perform(delete("/api/v1/groups/" + group + "/members/" + OWNER).with(actor(MEMBER)))
            .andExpect(status().isForbidden());
        mvc.perform(delete("/api/v1/groups/" + group + "/members/" + MEMBER).with(actor(OWNER)))
            .andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/groups/" + group).with(actor(MEMBER))).andExpect(status().isNotFound());
        mvc.perform(get("/internal/groups/" + group + "/memberships/" + MEMBER).header("X-Internal-Key", KEY))
            .andExpect(status().isOk()).andExpect(jsonPath("$.active").value(false))
            .andExpect(jsonPath("$.membershipId").doesNotExist());

        mvc.perform(post("/api/v1/invitations/" + invite + "/accept").with(actor(MEMBER)))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("membership_ended"));
        mvc.perform(post("/api/v1/invitations/" + spare + "/accept").with(actor(MEMBER)))
            .andExpect(status().isGone());
        String newEpoch = accept(invite(group), MEMBER).get("membershipId").asText();
        assertThat(newEpoch).isNotEqualTo(first);

        mvc.perform(post("/api/v1/groups/" + group + "/leave").with(actor(OWNER)))
            .andExpect(status().isConflict());
        String formerOwnerInvite = invite(group);
        mvc.perform(post("/api/v1/groups/" + group + "/transfer-ownership").with(actor(OWNER))
                .contentType(MediaType.APPLICATION_JSON).content("{\"newOwnerId\":\"" + MEMBER + "\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.ownerId").value(MEMBER.toString()));
        mvc.perform(post("/api/v1/invitations/" + formerOwnerInvite + "/accept").with(actor(OUTSIDER)))
            .andExpect(status().isGone());
        mvc.perform(post("/api/v1/groups/" + group + "/leave").with(actor(OWNER)))
            .andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/groups/" + group).with(actor(MEMBER)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.members.length()").value(1))
            .andExpect(jsonPath("$.members[0].role").value("OWNER"));
    }

    @Test
    void targetBoundDeclineIsIdempotentAndTokenIsHashed() throws Exception {
        UUID group = createGroup();
        var target = mvc.perform(post("/api/v1/groups/" + group + "/invitations")
                .with(actor(OWNER)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"channel\":\"EMAIL\",\"email\":\"member@example.test\"}"))
            .andExpect(status().isCreated()).andExpect(header().string("Cache-Control", "no-store"))
            .andReturn();
        var result = json.readTree(target.getResponse().getContentAsString());
        String token = result.get("token").asText();
        String hash = jdbc.queryForObject("SELECT token_hash FROM group_invitations WHERE id=?", String.class,
            UUID.fromString(result.get("invitationId").asText()));
        assertThat(hash).hasSize(64).isNotEqualTo(token);

        mvc.perform(post("/api/v1/invitations/" + token + "/accept").with(actor(OUTSIDER)))
            .andExpect(status().isNotFound());
        for (int n = 0; n < 2; n++) {
            mvc.perform(post("/api/v1/invitations/" + token + "/decline").with(actor(MEMBER)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.invitationStatus").value("DECLINED"));
        }
        mvc.perform(post("/api/v1/invitations/" + token + "/accept").with(actor(MEMBER)))
            .andExpect(status().isConflict());
    }

    @Test
    void phoneCanFindTheIntendedAccount() throws Exception {
        UUID group = createGroup();
        var response = mvc.perform(post("/api/v1/groups/" + group + "/invitations")
                .with(actor(OWNER)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"channel\":\"PHONE\",\"phone\":\"+15550000001\"}"))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String token = json.readTree(response).get("token").asText();
        assertThat(accept(token, MEMBER).get("membershipStatus").asText()).isEqualTo("active");
    }

    @Test
    void guardsExpiryAgeAccountsAndPolicyOutage() throws Exception {
        UUID group = createGroup();
        String token = invite(group);

        mvc.perform(post("/api/v1/invitations/" + token + "/accept").with(actor(MINOR)))
            .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("group_age_ineligible"));
        mvc.perform(post("/api/v1/invitations/" + token + "/accept").with(actor(SUSPENDED)))
            .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("inactive_account"));
        mvc.perform(get("/api/v1/groups").with(jwt().jwt(j -> j.subject(OWNER.toString()).claim("securityEpoch", UUID.randomUUID().toString()))))
            .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/groups").with(jwt().jwt(j -> j.subject(OWNER.toString()))))
            .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/groups"))
            .andExpect(status().isUnauthorized());

        POLICY_READY.set(false);
        mvc.perform(post("/api/v1/invitations/" + token + "/accept").with(actor(MEMBER)))
            .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("policy_unavailable"));
        POLICY_READY.set(true);
        jdbc.update("UPDATE group_invitations SET expires_at=? WHERE group_id=?",
            OffsetDateTime.now().minusMinutes(1), group);
        mvc.perform(post("/api/v1/invitations/" + token + "/accept").with(actor(MEMBER)))
            .andExpect(status().isGone()).andExpect(jsonPath("$.code").value("invitation_expired"));
    }

    @Test
    void simultaneousJoinsDoNotExceedCurrentLimit() throws Exception {
        UUID group = createGroup();
        String inviteA = invite(group);
        String inviteB = invite(group);
        MAX_SIZE.set(2); // Live policy update applies to already-issued invitations.
        var pool = Executors.newFixedThreadPool(2);
        try {
            var a = pool.submit(() -> mvc.perform(post("/api/v1/invitations/" + inviteA + "/accept").with(actor(MEMBER)))
                .andReturn().getResponse().getStatus());
            var b = pool.submit(() -> mvc.perform(post("/api/v1/invitations/" + inviteB + "/accept").with(actor(OUTSIDER)))
                .andReturn().getResponse().getStatus());
            assertThat(java.util.List.of(a.get(), b.get())).containsExactlyInAnyOrder(200, 409);
            assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM group_memberships WHERE group_id=? AND active=TRUE", Long.class, group))
                .isEqualTo(2L);
        } finally {
            pool.shutdownNow();
        }
    }

    private UUID createGroup() throws Exception {
        var response = mvc.perform(post("/api/v1/groups").with(actor(OWNER))
                .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Demo group\"}"))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return UUID.fromString(json.readTree(response).get("groupId").asText());
    }

    private String invite(UUID group) throws Exception {
        var response = mvc.perform(post("/api/v1/groups/" + group + "/invitations").with(actor(OWNER))
                .contentType(MediaType.APPLICATION_JSON).content("{\"channel\":\"LINK\"}"))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return json.readTree(response).get("token").asText();
    }

    private JsonNode accept(String token, UUID user) throws Exception {
        var response = mvc.perform(post("/api/v1/invitations/" + token + "/accept").with(actor(user)))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return json.readTree(response);
    }

    private static RequestPostProcessor actor(UUID id) {
        return jwt().jwt(j -> j.subject(id.toString()).claim("securityEpoch", EPOCH));
    }

    private static HttpServer startDependencies() {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/internal/policies/effective", ex -> {
                if (!internal(ex)) return;
                if (!POLICY_READY.get()) { send(ex, 503, "{}"); return; }
                send(ex, 200, "{\"minGroupSize\":2,\"maxGroupSize\":" + MAX_SIZE.get() +
                    ",\"minJoinAge\":18,\"maxJoinAge\":120}");
            });
            server.createContext("/internal/users/", ex -> {
                if (!internal(ex)) return;
                var path = ex.getRequestURI().getPath();
                UUID id;
                if (path.endsWith("/lookup")) {
                    var query = ex.getRequestURI().getQuery();
                    if (!"email=member@example.test".equals(query) && !"phone=+15550000001".equals(query)) {
                        send(ex, 404, "{}"); return;
                    }
                    id = MEMBER;
                } else {
                    id = UUID.fromString(path.substring(path.lastIndexOf('/') + 1));
                }
                String dob = MINOR.equals(id) ? java.time.LocalDate.now().minusYears(10).toString() : "2000-05-04";
                String state = SUSPENDED.equals(id) ? "SUSPENDED" : "ACTIVE";
                send(ex, 200, "{\"id\":\"" + id + "\",\"dateOfBirth\":\"" + dob +
                    "\",\"status\":\"" + state + "\",\"securityEpoch\":\"" + EPOCH + "\",\"roles\":[\"MEMBER\"]}");
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static boolean internal(HttpExchange ex) throws IOException {
        if (KEY.equals(ex.getRequestHeaders().getFirst("X-Internal-Key"))) return true;
        send(ex, 401, "{}");
        return false;
    }

    private static void send(HttpExchange ex, int status, String value) throws IOException {
        var bytes = value.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(status, bytes.length);
        try (var stream = ex.getResponseBody()) { stream.write(bytes); }
    }
}
