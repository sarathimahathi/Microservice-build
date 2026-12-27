package com.circleup.media_service.security;

import com.circleup.media_service.config.GroupAuthorizationConfig;
import com.circleup.media_service.config.GroupAuthorizationProperties;
import com.circleup.media_service.exception.AuthenticationRequiredException;
import com.circleup.media_service.exception.AuthorizationServiceException;
import com.circleup.media_service.exception.GroupAccessDeniedException;
import com.circleup.media_service.exception.GroupPreconditionRequiredException;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class CircleGroupServiceAuthorizationContractTest {

    private static final String BASE_URL = "http://groups.circleup.test";
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final BearerTokenSupplier bearerTokenSupplier = new BearerTokenSupplier();
    private final CircleGroupServiceAuthorizationContract contract =
            new CircleGroupServiceAuthorizationContract(bearerTokenSupplier, objectMapper);

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void forwardsBearerJwtAndAllowsMemberWhenPhotosRuleIsEnabled() {
        UUID groupId = UUID.randomUUID();
        String actorId = "user-asha-1";
        String token = "signed.caller.jwt";
        setJwtContext(actorId, token);

        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        RestClientGroupAuthorizationClient client = new RestClientGroupAuthorizationClient(builder.build(), contract);

        String responseJson = """
                {
                  "id": "%s",
                  "name": "Weekend Trip",
                  "owner": "%s",
                  "members": [
                    {"uid": "%s", "name": "asha", "membership": "%s"}
                  ],
                  "rules": {
                    "capacity": 20,
                    "photos": true,
                    "minimum": 1,
                    "imageMb": 10,
                    "storageMb": 200
                  }
                }
                """.formatted(groupId, actorId, actorId, UUID.randomUUID());

        server.expect(requestTo(BASE_URL + "/api/groups/" + groupId))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andRespond(withSuccess(responseJson, MediaType.APPLICATION_JSON));

        assertThatCode(() -> client.verifyUploadPermission(groupId.toString(), actorId))
                .doesNotThrowAnyException();

        assertThat(client.getResolvedMediaLimits(groupId.toString()))
                .isEqualTo(new GroupAuthorizationContract.GroupMediaLimits(
                        10L * 1024L * 1024L,
                        200L * 1024L * 1024L
                ));

        server.verify();
    }

    @Test
    void deniesWhenPhotosRuleIsDisabledNonMemberOrBelowMinimumPolicy() {
        UUID groupId = UUID.randomUUID();
        String actorId = "user-ravi-2";
        String token = "caller.jwt.token";
        setJwtContext(actorId, token);

        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        RestClientGroupAuthorizationClient client = new RestClientGroupAuthorizationClient(builder.build(), contract);

        String photosDisabledJson = """
                {
                  "id": "%s",
                  "name": "No Photos Circle",
                  "owner": "%s",
                  "members": [{"uid": "%s", "name": "ravi", "membership": "%s"}],
                  "rules": {"photos": false, "minimum": 1}
                }
                """.formatted(groupId, actorId, actorId, UUID.randomUUID());

        String nonMemberJson = """
                {
                  "id": "%s",
                  "name": "Other Circle",
                  "owner": "someone-else",
                  "members": [{"uid": "someone-else", "name": "owner", "membership": "%s"}],
                  "rules": {"photos": true, "minimum": 1}
                }
                """.formatted(groupId, UUID.randomUUID());

        String belowMinimumJson = """
                {
                  "id": "%s",
                  "name": "Minimum Two Circle",
                  "owner": "%s",
                  "members": [{"uid": "%s", "name": "ravi", "membership": "%s"}],
                  "rules": {"photos": true, "minimum": 2}
                }
                """.formatted(groupId, actorId, actorId, UUID.randomUUID());

        String zeroImageLimitJson = """
                {
                  "id": "%s",
                  "name": "Zero Image Limit Circle",
                  "owner": "%s",
                  "members": [{"uid": "%s", "name": "ravi", "membership": "%s"}],
                  "rules": {"photos": true, "minimum": 1, "imageMb": 0, "storageMb": 10}
                }
                """.formatted(groupId, actorId, actorId, UUID.randomUUID());

        server.expect(requestTo(BASE_URL + "/api/groups/" + groupId))
                .andRespond(withSuccess(photosDisabledJson, MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE_URL + "/api/groups/" + groupId))
                .andRespond(withSuccess(nonMemberJson, MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE_URL + "/api/groups/" + groupId))
                .andRespond(withSuccess(belowMinimumJson, MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE_URL + "/api/groups/" + groupId))
                .andRespond(withSuccess(zeroImageLimitJson, MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.verifyUploadPermission(groupId.toString(), actorId))
                .isInstanceOf(GroupAccessDeniedException.class);
        assertThatThrownBy(() -> client.verifyReadPermission(groupId.toString(), actorId))
                .isInstanceOf(GroupAccessDeniedException.class);
        assertThatThrownBy(() -> client.verifyWritePermission(groupId.toString(), actorId))
                .isInstanceOf(GroupAccessDeniedException.class);
        assertThatThrownBy(() -> client.verifyUploadPermission(groupId.toString(), actorId))
                .isInstanceOf(GroupAccessDeniedException.class);

        server.verify();
    }

    @Test
    void handlesHttpStatuses403_404_428_401And500Safely() {
        UUID groupId = UUID.randomUUID();
        String actorId = "user-3";
        setJwtContext(actorId, "caller.token");

        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        RestClientGroupAuthorizationClient client = new RestClientGroupAuthorizationClient(builder.build(), contract);

        server.expect(requestTo(BASE_URL + "/api/groups/" + groupId)).andRespond(withStatus(HttpStatus.FORBIDDEN));
        server.expect(requestTo(BASE_URL + "/api/groups/" + groupId)).andRespond(withStatus(HttpStatus.NOT_FOUND));
        server.expect(requestTo(BASE_URL + "/api/groups/" + groupId)).andRespond(withStatus(HttpStatus.PRECONDITION_REQUIRED));
        server.expect(requestTo(BASE_URL + "/api/groups/" + groupId)).andRespond(withStatus(HttpStatus.UNAUTHORIZED));
        server.expect(requestTo(BASE_URL + "/api/groups/" + groupId)).andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

        assertThatThrownBy(() -> client.verifyReadPermission(groupId.toString(), actorId))
                .isInstanceOf(GroupAccessDeniedException.class);
        assertThatThrownBy(() -> client.verifyReadPermission(groupId.toString(), actorId))
                .isInstanceOf(GroupAccessDeniedException.class);
        assertThatThrownBy(() -> client.verifyReadPermission(groupId.toString(), actorId))
                .isInstanceOf(GroupPreconditionRequiredException.class);
        assertThatThrownBy(() -> client.verifyReadPermission(groupId.toString(), actorId))
                .isInstanceOf(AuthorizationServiceException.class)
                .hasMessageContaining("rejected authentication");
        assertThatThrownBy(() -> client.verifyReadPermission(groupId.toString(), actorId))
                .isInstanceOf(AuthorizationServiceException.class);

        server.verify();
    }

    @Test
    void failsClosedOnMalformedResponsesInvalidGroupUuidAndMissingOrMismatchedJwt() {
        UUID groupId = UUID.randomUUID();
        String actorId = "user-4";

        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        RestClientGroupAuthorizationClient client = new RestClientGroupAuthorizationClient(builder.build(), contract);

        // Missing SecurityContext JWT -> 401 without calling Group Service
        assertThatThrownBy(() -> client.verifyUploadPermission(groupId.toString(), actorId))
                .isInstanceOf(AuthenticationRequiredException.class);

        // Mismatched subject -> 401 without calling Group Service
        setJwtContext("different-user", "other.token");
        assertThatThrownBy(() -> client.verifyUploadPermission(groupId.toString(), actorId))
                .isInstanceOf(AuthenticationRequiredException.class);

        // Non-UUID groupId -> 400 without calling Group Service
        setJwtContext(actorId, "valid.token");
        assertThatThrownBy(() -> client.verifyUploadPermission("not-a-uuid", actorId))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("UUID");

        server.expect(requestTo(BASE_URL + "/api/groups/" + groupId))
                .andRespond(withSuccess("{broken-json", MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE_URL + "/api/groups/" + groupId))
                .andRespond(withSuccess("{\"id\":\"" + groupId + "\",\"members\":[]}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE_URL + "/api/groups/" + groupId))
                .andRespond(withSuccess("{\"id\":\"" + UUID.randomUUID() + "\",\"members\":[{\"uid\":\""
                        + actorId + "\"}],\"rules\":{\"photos\":true}}", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.verifyReadPermission(groupId.toString(), actorId))
                .isInstanceOf(AuthorizationServiceException.class);
        assertThatThrownBy(() -> client.verifyReadPermission(groupId.toString(), actorId))
                .isInstanceOf(AuthorizationServiceException.class);
        assertThatThrownBy(() -> client.verifyReadPermission(groupId.toString(), actorId))
                .isInstanceOf(AuthorizationServiceException.class);

        server.verify();
    }

    @Test
    void mapsBoundedReadTimeoutAndConnectionFailureToUnavailable() throws Exception {
        UUID groupId = UUID.randomUUID();
        String actorId = "user-timeout";
        setJwtContext(actorId, "caller.jwt");

        CountDownLatch releaseSocket = new CountDownLatch(1);
        int hangingPort;
        try (ServerSocket serverSocket = new ServerSocket(0);
             ExecutorService executor = Executors.newSingleThreadExecutor()) {
            hangingPort = serverSocket.getLocalPort();
            executor.submit(() -> {
                try (Socket socket = serverSocket.accept()) {
                    releaseSocket.await(5, TimeUnit.SECONDS);
                } catch (Exception ignored) {
                }
                return null;
            });

            GroupAuthorizationProperties props = new GroupAuthorizationProperties();
            props.setEnabled(true);
            props.setContractVerified(true);
            props.setBaseUrl("http://127.0.0.1:" + hangingPort);
            props.setConnectTimeoutMs(300);
            props.setReadTimeoutMs(250);

            RestClientGroupAuthorizationClient client = new RestClientGroupAuthorizationClient(
                    GroupAuthorizationConfig.buildRestClient(RestClient.builder(), props),
                    contract
            );

            assertThatThrownBy(() -> client.verifyReadPermission(groupId.toString(), actorId))
                    .isInstanceOf(AuthorizationServiceException.class)
                    .hasMessageContaining("unavailable or timed out");

            releaseSocket.countDown();
        }
    }

    @Test
    void activatesConcreteContractBeanOnlyWhenBothFlagsAndBaseUrlAreConfigured() {
        // Default -> UnconfiguredGroupAuthorizationClient
        new ApplicationContextRunner()
                .withUserConfiguration(
                        GroupAuthorizationConfig.class,
                        BearerTokenSupplier.class,
                        CircleGroupServiceAuthorizationContract.class
                )
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .run(ctx -> {
                    assertThat(ctx).hasNotFailed();
                    assertThat(ctx.getBean(GroupAuthorizationClient.class))
                            .isInstanceOf(UnconfiguredGroupAuthorizationClient.class);
                    assertThat(ctx.getBeansOfType(CircleGroupServiceAuthorizationContract.class)).isEmpty();
                });

        // enabled=true without contract-verified=true -> fail-fast
        new ApplicationContextRunner()
                .withUserConfiguration(
                        GroupAuthorizationConfig.class,
                        BearerTokenSupplier.class,
                        CircleGroupServiceAuthorizationContract.class
                )
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withPropertyValues(
                        "media.security.group-service.enabled=true",
                        "media.security.group-service.base-url=http://groups.circleup.test"
                )
                .run(ctx -> assertThat(ctx).hasFailed());

        // Both true + valid baseUrl -> activates RestClientGroupAuthorizationClient backed by concrete contract
        new ApplicationContextRunner()
                .withUserConfiguration(
                        GroupAuthorizationConfig.class,
                        BearerTokenSupplier.class,
                        CircleGroupServiceAuthorizationContract.class
                )
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withPropertyValues(
                        "media.security.group-service.enabled=true",
                        "media.security.group-service.contract-verified=true",
                        "media.security.group-service.base-url=http://groups.circleup.test"
                )
                .run(ctx -> {
                    assertThat(ctx).hasNotFailed();
                    assertThat(ctx.getBean(GroupAuthorizationClient.class))
                            .isInstanceOf(RestClientGroupAuthorizationClient.class);
                    assertThat(ctx.getBean(CircleGroupServiceAuthorizationContract.class)).isNotNull();
                });
    }

    private void setJwtContext(String subject, String tokenValue) {
        Jwt jwt = Jwt.withTokenValue(tokenValue)
                .header("alg", "RS256")
                .subject(subject)
                .issuedAt(Instant.now().minusSeconds(30))
                .expiresAt(Instant.now().plusSeconds(300))
                .build();
        JwtAuthenticationToken auth = new JwtAuthenticationToken(
                jwt,
                List.of(new SimpleGrantedAuthority("ROLE_circle-member")),
                subject
        );
        SecurityContextHolder.getContext().setAuthentication(auth);
    }
}
