package com.circleup.expense_service.client;

import com.circleup.expense_service.exception.ExternalServiceUnavailableException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.util.NoSuchElementException;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class RestGroupMembershipClientTest {

    private MockRestServiceServer server;
    private RestGroupMembershipClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://group-service.test");
        server = MockRestServiceServer.bindTo(builder).build();
        client = new RestGroupMembershipClient(builder.build(), "/internal/groups/{groupId}/members/validate");
    }

    @Test
    void shouldAllowValidGroupAndMembers() {
        server.expect(requestTo("http://group-service.test/internal/groups/group-1/members/validate"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess(
                        "{\"groupExists\":true,\"actorAuthorized\":true,\"allMembersValid\":true}",
                        MediaType.APPLICATION_JSON
                ));

        assertDoesNotThrow(() -> client.validateGroupMembers("group-1", "user-1", Set.of("user-1", "user-2")));
        server.verify();
    }

    @Test
    void shouldRejectNonExistentGroupAndUnauthorizedMember() {
        server.expect(requestTo("http://group-service.test/internal/groups/missing/members/validate"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertThrows(NoSuchElementException.class,
                () -> client.validateGroupAccess("missing", "user-1"));

        server.reset();
        server.expect(requestTo("http://group-service.test/internal/groups/group-1/members/validate"))
                .andRespond(withSuccess(
                        "{\"groupExists\":true,\"actorAuthorized\":false,\"allMembersValid\":false}",
                        MediaType.APPLICATION_JSON
                ));

        assertThrows(AccessDeniedException.class,
                () -> client.validateGroupAccess("group-1", "outsider"));
    }

    @Test
    void shouldTranslateDownstreamFailureAndUnreachableHostTo503WithoutLeakingUrl() {
        server.expect(requestTo("http://group-service.test/internal/groups/group-1/members/validate"))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

        ExternalServiceUnavailableException ex = assertThrows(
                ExternalServiceUnavailableException.class,
                () -> client.validateGroupAccess("group-1", "user-1")
        );
        assertFalse(ex.getMessage().contains("group-service.test"));

        RestClient.Builder failingBuilder = RestClient.builder()
                .baseUrl("http://unreachable.test")
                .requestFactory((uri, method) -> {
                    throw new ResourceAccessException("Connection refused");
                });
        RestGroupMembershipClient failingClient = new RestGroupMembershipClient(
                failingBuilder.build(),
                "/validate"
        );
        ExternalServiceUnavailableException connEx = assertThrows(
                ExternalServiceUnavailableException.class,
                () -> failingClient.validateGroupAccess("group-1", "user-1")
        );
        assertFalse(connEx.getMessage().contains("unreachable.test"));
    }

    @Test
    void shouldRejectBlankBaseUrlWhenEnabled() {
        assertThrows(IllegalStateException.class,
                () -> new RestGroupMembershipClient("", "/validate", 2000, 3000));
        assertThrows(IllegalStateException.class,
                () -> new RestGroupMembershipClient("http://localhost:8082", "", 2000, 3000));
    }
}
