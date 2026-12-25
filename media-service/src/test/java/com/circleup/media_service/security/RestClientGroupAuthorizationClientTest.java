package com.circleup.media_service.security;

import com.circleup.media_service.config.GroupAuthorizationConfig;
import com.circleup.media_service.config.GroupAuthorizationProperties;
import com.circleup.media_service.exception.AuthenticationRequiredException;
import com.circleup.media_service.exception.AuthorizationServiceException;
import com.circleup.media_service.exception.GroupAccessDeniedException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * Tests {@link RestClientGroupAuthorizationClient} HTTP transport, error/timeout mapping,
 * malformed-response fail-closed behavior, and strict activation guards.
 *
 * <p>Uses a test-only {@link ProvisionalTestGroupContract} fixture solely to exercise real
 * {@link RestClient} HTTP interactions without inventing or freezing a production Group Service
 * API contract.
 */
class RestClientGroupAuthorizationClientTest {

    private static final String BASE_URL = "http://group-service.test";
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void allowsAuthorizedRequestsAndRejectsExplicitDenialsViaMockedHttp() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        RestClientGroupAuthorizationClient client = new RestClientGroupAuthorizationClient(
                builder.build(),
                new ProvisionalTestGroupContract(objectMapper)
        );

        server.expect(requestTo(BASE_URL + "/provisional-test-only/groups/group-1/authorize?actor=user-1&action=UPLOAD"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"authorized\":true}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE_URL + "/provisional-test-only/groups/group-1/authorize?actor=user-1&action=READ"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"authorized\":true}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE_URL + "/provisional-test-only/groups/group-1/authorize?actor=user-1&action=WRITE"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"authorized\":true}", MediaType.APPLICATION_JSON));

        // Explicit 403 HTTP denial
        server.expect(requestTo(BASE_URL + "/provisional-test-only/groups/group-1/authorize?actor=outsider&action=UPLOAD"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withStatus(HttpStatus.FORBIDDEN));

        // Explicit JSON denial
        server.expect(requestTo(BASE_URL + "/provisional-test-only/groups/group-1/authorize?actor=removed&action=READ"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"authorized\":false}", MediaType.APPLICATION_JSON));

        assertThatCode(() -> client.verifyUploadPermission("group-1", "user-1")).doesNotThrowAnyException();
        assertThatCode(() -> client.verifyReadPermission("group-1", "user-1")).doesNotThrowAnyException();
        assertThatCode(() -> client.verifyWritePermission("group-1", "user-1")).doesNotThrowAnyException();

        assertThatThrownBy(() -> client.verifyUploadPermission("group-1", "outsider"))
                .isInstanceOf(GroupAccessDeniedException.class);
        assertThatThrownBy(() -> client.verifyReadPermission("group-1", "removed"))
                .isInstanceOf(GroupAccessDeniedException.class);

        server.verify();
    }

    @Test
    void failsClosedWithServiceUnavailableOnMalformedResponsesAndUpstreamErrors() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        RestClientGroupAuthorizationClient client = new RestClientGroupAuthorizationClient(
                builder.build(),
                new ProvisionalTestGroupContract(objectMapper)
        );

        // Malformed JSON
        server.expect(requestTo(BASE_URL + "/provisional-test-only/groups/group-1/authorize?actor=user-1&action=READ"))
                .andRespond(withSuccess("{not-valid-json", MediaType.APPLICATION_JSON));
        // Missing expected field
        server.expect(requestTo(BASE_URL + "/provisional-test-only/groups/group-1/authorize?actor=user-1&action=READ"))
                .andRespond(withSuccess("{\"unexpected\":true}", MediaType.APPLICATION_JSON));
        // Upstream 500
        server.expect(requestTo(BASE_URL + "/provisional-test-only/groups/group-1/authorize?actor=user-1&action=WRITE"))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));
        // Upstream 503
        server.expect(requestTo(BASE_URL + "/provisional-test-only/groups/group-1/authorize?actor=user-1&action=UPLOAD"))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        // Unexpected 404 (must NOT grant access and should fail closed as 503 contract/upstream failure)
        server.expect(requestTo(BASE_URL + "/provisional-test-only/groups/group-1/authorize?actor=user-1&action=READ"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertThatThrownBy(() -> client.verifyReadPermission("group-1", "user-1"))
                .isInstanceOf(AuthorizationServiceException.class);
        assertThatThrownBy(() -> client.verifyReadPermission("group-1", "user-1"))
                .isInstanceOf(AuthorizationServiceException.class);
        assertThatThrownBy(() -> client.verifyWritePermission("group-1", "user-1"))
                .isInstanceOf(AuthorizationServiceException.class);
        assertThatThrownBy(() -> client.verifyUploadPermission("group-1", "user-1"))
                .isInstanceOf(AuthorizationServiceException.class);
        assertThatThrownBy(() -> client.verifyReadPermission("group-1", "user-1"))
                .isInstanceOf(AuthorizationServiceException.class);

        server.verify();
    }

    @Test
    void enforcesBoundedReadTimeoutAndMapsTimeoutOrConnectionRefusalToServiceUnavailable() throws Exception {
        CountDownLatch releaseSocket = new CountDownLatch(1);
        int hangingPort;
        try (ServerSocket serverSocket = new ServerSocket(0);
             ExecutorService executor = Executors.newSingleThreadExecutor()) {
            hangingPort = serverSocket.getLocalPort();
            executor.submit(() -> {
                try (Socket clientSocket = serverSocket.accept()) {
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

            RestClient boundedRestClient = GroupAuthorizationConfig.buildRestClient(RestClient.builder(), props);
            RestClientGroupAuthorizationClient client = new RestClientGroupAuthorizationClient(
                    boundedRestClient,
                    new ProvisionalTestGroupContract(objectMapper)
            );

            long startedMs = System.currentTimeMillis();
            assertThatThrownBy(() -> client.verifyReadPermission("group-1", "user-1"))
                    .isInstanceOf(AuthorizationServiceException.class)
                    .hasMessageContaining("unavailable or timed out");
            long elapsedMs = System.currentTimeMillis() - startedMs;
            assertThat(elapsedMs).isLessThan(3000L);

            releaseSocket.countDown();
        }

        // Closed port -> connection refused -> 503
        int closedPort;
        try (ServerSocket closedSocket = new ServerSocket(0)) {
            closedPort = closedSocket.getLocalPort();
        }
        GroupAuthorizationProperties closedProps = new GroupAuthorizationProperties();
        closedProps.setEnabled(true);
        closedProps.setContractVerified(true);
        closedProps.setBaseUrl("http://127.0.0.1:" + closedPort);
        closedProps.setConnectTimeoutMs(300);
        closedProps.setReadTimeoutMs(300);

        RestClientGroupAuthorizationClient closedClient = new RestClientGroupAuthorizationClient(
                GroupAuthorizationConfig.buildRestClient(RestClient.builder(), closedProps),
                new ProvisionalTestGroupContract(objectMapper)
        );
        assertThatThrownBy(() -> closedClient.verifyUploadPermission("group-1", "user-1"))
                .isInstanceOf(AuthorizationServiceException.class);
    }

    @Test
    void rejectsInvalidActorAndGroupIdentifiersBeforeMakingHttpRequests() {
        AtomicInteger contractInvocations = new AtomicInteger();
        RestClientGroupAuthorizationClient client = new RestClientGroupAuthorizationClient(
                RestClient.builder().baseUrl(BASE_URL).build(),
                (restClient, groupId, actorUserId, action) -> {
                    contractInvocations.incrementAndGet();
                    return GroupAuthorizationContract.AuthorizationDecision.allow();
                }
        );

        assertThatThrownBy(() -> client.verifyUploadPermission("group-1", "   "))
                .isInstanceOf(AuthenticationRequiredException.class);
        assertThatThrownBy(() -> client.verifyReadPermission("group-1", "a".repeat(101)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> client.verifyWritePermission("   ", "user-1"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> client.verifyWritePermission("g".repeat(101), "user-1"))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(contractInvocations.get()).isZero();
    }

    @Test
    void cannotActivateAdapterWithoutExplicitEnableContractVerifiedBaseUrlAndContractBean() {
        // Default -> UnconfiguredGroupAuthorizationClient
        new ApplicationContextRunner()
                .withUserConfiguration(GroupAuthorizationConfig.class)
                .run(ctx -> {
                    assertThat(ctx).hasNotFailed();
                    assertThat(ctx.getBean(GroupAuthorizationClient.class))
                            .isInstanceOf(UnconfiguredGroupAuthorizationClient.class);
                });

        // enabled=true without contract-verified=true -> fails fast
        new ApplicationContextRunner()
                .withUserConfiguration(GroupAuthorizationConfig.class)
                .withBean(GroupAuthorizationContract.class, () -> new ProvisionalTestGroupContract(objectMapper))
                .withPropertyValues(
                        "media.security.group-service.enabled=true",
                        "media.security.group-service.base-url=http://127.0.0.1:8083"
                )
                .run(ctx -> assertThat(ctx).hasFailed());

        // enabled=true + contract-verified=true without GroupAuthorizationContract bean -> fails fast
        new ApplicationContextRunner()
                .withUserConfiguration(GroupAuthorizationConfig.class)
                .withPropertyValues(
                        "media.security.group-service.enabled=true",
                        "media.security.group-service.contract-verified=true",
                        "media.security.group-service.base-url=http://127.0.0.1:8083"
                )
                .run(ctx -> assertThat(ctx).hasFailed());

        // enabled=true + contract-verified=true + non-http URL -> fails fast
        new ApplicationContextRunner()
                .withUserConfiguration(GroupAuthorizationConfig.class)
                .withBean(GroupAuthorizationContract.class, () -> new ProvisionalTestGroupContract(objectMapper))
                .withPropertyValues(
                        "media.security.group-service.enabled=true",
                        "media.security.group-service.contract-verified=true",
                        "media.security.group-service.base-url=ftp://invalid-scheme:8083"
                )
                .run(ctx -> assertThat(ctx).hasFailed());

        // All prerequisites explicitly supplied -> activates RestClientGroupAuthorizationClient
        new ApplicationContextRunner()
                .withUserConfiguration(GroupAuthorizationConfig.class)
                .withBean(GroupAuthorizationContract.class, () -> new ProvisionalTestGroupContract(objectMapper))
                .withPropertyValues(
                        "media.security.group-service.enabled=true",
                        "media.security.group-service.contract-verified=true",
                        "media.security.group-service.base-url=http://127.0.0.1:8083",
                        "media.security.group-service.connect-timeout-ms=1500",
                        "media.security.group-service.read-timeout-ms=2500"
                )
                .run(ctx -> {
                    assertThat(ctx).hasNotFailed();
                    assertThat(ctx.getBean(GroupAuthorizationClient.class))
                            .isInstanceOf(RestClientGroupAuthorizationClient.class);
                });
    }

    /**
     * TEST-ONLY PROVISIONAL FIXTURE.
     * Demonstrates how an eventual Group Service contract plugs into {@link GroupAuthorizationContract};
     * this endpoint path and JSON structure are NOT a production CircleUp contract.
     */
    private static final class ProvisionalTestGroupContract implements GroupAuthorizationContract {

        private final ObjectMapper objectMapper;

        private ProvisionalTestGroupContract(ObjectMapper objectMapper) {
            this.objectMapper = objectMapper;
        }

        @Override
        public AuthorizationDecision evaluate(
                RestClient restClient,
                String groupId,
                String actorUserId,
                GroupPermissionAction action
        ) {
            String rawBody = restClient.get()
                    .uri("/provisional-test-only/groups/{groupId}/authorize?actor={actor}&action={action}",
                            groupId, actorUserId, action.name())
                    .retrieve()
                    .body(String.class);

            if (rawBody == null || rawBody.isBlank()) {
                return AuthorizationDecision.unavailable("Empty authorization response");
            }
            try {
                JsonNode root = objectMapper.readTree(rawBody);
                if (!root.has("authorized") || !root.get("authorized").isBoolean()) {
                    return AuthorizationDecision.unavailable("Malformed authorization payload");
                }
                return root.get("authorized").asBoolean()
                        ? AuthorizationDecision.allow()
                        : AuthorizationDecision.deny("Actor denied by Group Service");
            } catch (JacksonException ex) {
                return AuthorizationDecision.unavailable("Unparseable authorization payload");
            }
        }
    }
}
