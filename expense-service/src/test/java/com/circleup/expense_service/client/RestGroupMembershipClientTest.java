package com.circleup.expense_service.client;

import com.circleup.expense_service.exception.ExternalServiceUnavailableException;
import com.circleup.expense_service.exception.GroupPreconditionRequiredException;
import com.circleup.expense_service.security.BearerTokenSupplier;
import java.time.Instant;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class RestGroupMembershipClientTest {

    private static final UUID GROUP_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID MISSING_GROUP_ID = UUID.fromString("99999999-9999-4999-8999-999999999999");

    private MockRestServiceServer server;
    private RestGroupMembershipClient client;
    private BearerTokenSupplier bearerTokenSupplier;
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://group-service.test");
        server = MockRestServiceServer.bindTo(builder).build();
        bearerTokenSupplier = new BearerTokenSupplier();
        objectMapper = new ObjectMapper();
        client = new RestGroupMembershipClient(
                builder.build(),
                "/api/groups/{groupId}",
                bearerTokenSupplier,
                objectMapper
        );
        authenticateAs("user-1", "test-bearer-token-123");
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void shouldForwardBearerTokenAndAllowValidGroupMembersWhenExpensesEnabled() {
        server.expect(requestTo("http://group-service.test/api/groups/" + GROUP_ID))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer test-bearer-token-123"))
                .andRespond(withSuccess(
                        groupPayload(GROUP_ID, true, "\"user-1\"", "\"user-2\""),
                        MediaType.APPLICATION_JSON
                ));

        assertDoesNotThrow(() -> client.validateGroupMembers(
                GROUP_ID.toString(),
                "user-1",
                Set.of("user-1", "user-2")
        ));
        server.verify();
    }

    @Test
    void shouldRejectNonMemberParticipantOrCallerOrDisabledExpenses() {
        server.expect(requestTo("http://group-service.test/api/groups/" + GROUP_ID))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(
                        groupPayload(GROUP_ID, true, "\"user-1\"", "\"user-2\""),
                        MediaType.APPLICATION_JSON
                ));

        assertThrows(AccessDeniedException.class, () -> client.validateGroupMembers(
                GROUP_ID.toString(),
                "user-1",
                Set.of("user-1", "outsider")
        ));

        server.reset();
        authenticateAs("outsider", "outsider-token");
        server.expect(requestTo("http://group-service.test/api/groups/" + GROUP_ID))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(
                        groupPayload(GROUP_ID, true, "\"user-1\"", "\"user-2\""),
                        MediaType.APPLICATION_JSON
                ));

        assertThrows(AccessDeniedException.class, () -> client.validateGroupAccess(
                GROUP_ID.toString(),
                "outsider"
        ));

        server.reset();
        authenticateAs("user-1", "user-1-token");
        server.expect(requestTo("http://group-service.test/api/groups/" + GROUP_ID))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(
                        groupPayload(GROUP_ID, false, "\"user-1\"", "\"user-2\""),
                        MediaType.APPLICATION_JSON
                ));

        assertThrows(AccessDeniedException.class, () -> client.validateGroupAccess(
                GROUP_ID.toString(),
                "user-1"
        ));
    }

    @Test
    void shouldTranslate403_404_428AndInvalidUuidProperly() {
        server.expect(requestTo("http://group-service.test/api/groups/" + MISSING_GROUP_ID))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));
        assertThrows(NoSuchElementException.class,
                () -> client.validateGroupAccess(MISSING_GROUP_ID.toString(), "user-1"));

        server.reset();
        server.expect(requestTo("http://group-service.test/api/groups/" + GROUP_ID))
                .andRespond(withStatus(HttpStatus.FORBIDDEN));
        assertThrows(AccessDeniedException.class,
                () -> client.validateGroupAccess(GROUP_ID.toString(), "user-1"));

        server.reset();
        server.expect(requestTo("http://group-service.test/api/groups/" + GROUP_ID))
                .andRespond(withStatus(HttpStatus.PRECONDITION_REQUIRED));
        assertThrows(GroupPreconditionRequiredException.class,
                () -> client.validateGroupAccess(GROUP_ID.toString(), "user-1"));

        assertThrows(IllegalArgumentException.class,
                () -> client.validateGroupAccess("not-a-uuid", "user-1"));
    }

    @Test
    void shouldFailClosedOn5xx401MalformedPayloadTimeoutAndMissingTokenWithoutLeakingUrl() {
        server.expect(requestTo("http://group-service.test/api/groups/" + GROUP_ID))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));
        ExternalServiceUnavailableException ex = assertThrows(
                ExternalServiceUnavailableException.class,
                () -> client.validateGroupAccess(GROUP_ID.toString(), "user-1")
        );
        assertFalse(ex.getMessage().contains("group-service.test"));

        server.reset();
        server.expect(requestTo("http://group-service.test/api/groups/" + GROUP_ID))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED));
        assertThrows(ExternalServiceUnavailableException.class,
                () -> client.validateGroupAccess(GROUP_ID.toString(), "user-1"));

        server.reset();
        server.expect(requestTo("http://group-service.test/api/groups/" + GROUP_ID))
                .andRespond(withSuccess("{\"id\":\"" + GROUP_ID + "\"}", MediaType.APPLICATION_JSON));
        assertThrows(ExternalServiceUnavailableException.class,
                () -> client.validateGroupAccess(GROUP_ID.toString(), "user-1"));

        RestClient.Builder failingBuilder = RestClient.builder()
                .baseUrl("http://unreachable.test")
                .requestFactory((uri, method) -> {
                    throw new ResourceAccessException("Read timed out");
                });
        RestGroupMembershipClient failingClient = new RestGroupMembershipClient(
                failingBuilder.build(),
                "/api/groups/{groupId}",
                bearerTokenSupplier,
                objectMapper
        );
        ExternalServiceUnavailableException connEx = assertThrows(
                ExternalServiceUnavailableException.class,
                () -> failingClient.validateGroupAccess(GROUP_ID.toString(), "user-1")
        );
        assertFalse(connEx.getMessage().contains("unreachable.test"));

        SecurityContextHolder.clearContext();
        assertThrows(InsufficientAuthenticationException.class,
                () -> client.validateGroupAccess(GROUP_ID.toString(), "user-1"));
    }

    @Test
    void shouldRejectBlankBaseUrlWhenEnabled() {
        assertThrows(IllegalStateException.class,
                () -> new RestGroupMembershipClient(
                        "",
                        "/api/groups/{groupId}",
                        2000,
                        3000,
                        bearerTokenSupplier,
                        objectMapper
                ));
    }

    private static void authenticateAs(String subject, String tokenValue) {
        Jwt jwt = Jwt.withTokenValue(tokenValue)
                .header("alg", "RS256")
                .subject(subject)
                .issuedAt(Instant.now().minusSeconds(10))
                .expiresAt(Instant.now().plusSeconds(300))
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
    }

    private static String groupPayload(UUID groupId, boolean expensesEnabled, String... memberUids) {
        StringBuilder members = new StringBuilder();
        for (int i = 0; i < memberUids.length; i++) {
            if (i > 0) {
                members.append(',');
            }
            members.append("{\"uid\":").append(memberUids[i])
                    .append(",\"name\":\"Member ").append(i + 1)
                    .append("\",\"membership\":\"aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaa").append(i + 1).append("\"}");
        }
        return "{"
                + "\"id\":\"" + groupId + "\","
                + "\"name\":\"Test Group\","
                + "\"owner\":\"user-1\","
                + "\"invite\":\"bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb\","
                + "\"members\":[" + members + "],"
                + "\"rules\":{\"expenses\":" + expensesEnabled + ",\"photos\":true,\"minimum\":1}"
                + "}";
    }
}
