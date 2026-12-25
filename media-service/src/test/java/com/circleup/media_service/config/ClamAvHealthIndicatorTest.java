package com.circleup.media_service.config;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.Status;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ClamAvHealthIndicatorTest {

    @Test
    void rejectsNullProperties() {
        assertThatThrownBy(() -> new ClamAvHealthIndicator(null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void reportsUpWhenClamdRespondsPong() throws Exception {
        AtomicReference<String> receivedCommand = new AtomicReference<>();

        try (ServerSocket server = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
            Thread serverThread = startDaemonThread("clamav-health-up", () -> {
                try (Socket client = server.accept();
                     DataInputStream in = new DataInputStream(client.getInputStream());
                     OutputStream out = client.getOutputStream()) {
                    byte[] cmd = new byte[6];
                    in.readFully(cmd);
                    receivedCommand.set(new String(cmd, StandardCharsets.US_ASCII));

                    out.write("PONG\0".getBytes(StandardCharsets.US_ASCII));
                    out.flush();
                } catch (IOException ignored) {
                }
            });

            ClamAvHealthIndicator indicator = new ClamAvHealthIndicator(
                    createProperties(server.getLocalPort(), 1000, 1000));
            Health health = indicator.health();
            serverThread.join(2000);

            assertThat(receivedCommand.get()).isEqualTo("zPING\0");
            assertThat(health.getStatus()).isEqualTo(Status.UP);
            assertThat(health.getDetails())
                    .containsEntry("status", "PONG")
                    .doesNotContainKeys("host", "port", "endpoint", "accessKey", "secretKey");
        }
    }

    @Test
    void reportsDownOnInvalidResponse() throws Exception {
        try (MockPingServer server = new MockPingServer("HELLO\0")) {
            ClamAvHealthIndicator indicator = new ClamAvHealthIndicator(
                    createProperties(server.port(), 1000, 1000));

            Health health = indicator.health();

            assertThat(health.getStatus()).isEqualTo(Status.DOWN);
            assertThat(health.getDetails())
                    .containsEntry("reason", "Unexpected ClamAV ping response")
                    .doesNotContainKeys("host", "port");
        }
    }

    @Test
    void reportsDownOnClamAvErrorResponse() throws Exception {
        try (MockPingServer server = new MockPingServer("UNKNOWN COMMAND\0")) {
            ClamAvHealthIndicator indicator = new ClamAvHealthIndicator(
                    createProperties(server.port(), 1000, 1000));

            Health health = indicator.health();

            assertThat(health.getStatus()).isEqualTo(Status.DOWN);
            assertThat(health.getDetails())
                    .containsEntry("reason", "Unexpected ClamAV ping response")
                    .doesNotContainKeys("host", "port");
        }
    }

    @Test
    void reportsDownOnConnectionRefused() throws Exception {
        int unusedPort;
        try (ServerSocket temp = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            unusedPort = temp.getLocalPort();
        }

        ClamAvHealthIndicator indicator = new ClamAvHealthIndicator(
                createProperties(unusedPort, 1000, 1000));

        Health health = indicator.health();

        assertThat(health.getStatus()).isEqualTo(Status.DOWN);
        assertThat(health.getDetails().get("reason").toString())
                .contains("unreachable")
                .contains("ConnectException");
        assertThat(health.getDetails()).doesNotContainKeys("host", "port");
    }

    @Test
    void reportsDownOnReadTimeout() throws Exception {
        CountDownLatch serverHold = new CountDownLatch(1);
        try (ServerSocket server = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
            Thread serverThread = startDaemonThread("clamav-health-timeout", () -> {
                try (Socket client = server.accept();
                     DataInputStream in = new DataInputStream(client.getInputStream())) {
                    byte[] cmd = new byte[6];
                    in.readFully(cmd);
                    serverHold.await(3, TimeUnit.SECONDS);
                } catch (Exception ignored) {
                }
            });

            ClamAvHealthIndicator indicator = new ClamAvHealthIndicator(
                    createProperties(server.getLocalPort(), 1000, 200));
            Health health = indicator.health();

            serverHold.countDown();
            serverThread.join(2000);

            assertThat(health.getStatus()).isEqualTo(Status.DOWN);
            assertThat(health.getDetails())
                    .containsEntry("reason", "ClamAV ping timed out")
                    .doesNotContainKeys("host", "port");
        }
    }

    @Test
    void reportsDownOnMalformedOrEmptyResponses() throws Exception {
        for (String badResponse : new String[]{
                "",       // immediate EOF
                "PONG",   // missing null terminator
                "\0"      // empty response before null terminator
        }) {
            try (MockPingServer server = new MockPingServer(badResponse)) {
                ClamAvHealthIndicator indicator = new ClamAvHealthIndicator(
                        createProperties(server.port(), 1000, 1000));

                Health health = indicator.health();

                assertThat(health.getStatus()).isEqualTo(Status.DOWN);
                assertThat(health.getDetails()).containsKey("reason");
            }
        }
    }

    @Test
    void closesSocketAndBoundsOversizedResponse() throws Exception {
        AtomicBoolean clientClosedSocket = new AtomicBoolean(false);
        try (ServerSocket server = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
            Thread serverThread = startDaemonThread("clamav-health-oversized", () -> {
                try (Socket client = server.accept();
                     DataInputStream in = new DataInputStream(client.getInputStream());
                     OutputStream out = client.getOutputStream()) {
                    byte[] cmd = new byte[6];
                    in.readFully(cmd);

                    byte[] flood = new byte[ClamAvHealthIndicator.MAX_RESPONSE_BYTES + 256];
                    for (int i = 0; i < flood.length; i++) {
                        flood[i] = 'X';
                    }
                    try {
                        out.write(flood);
                        out.flush();
                    } catch (IOException ignored) {
                    }
                    clientClosedSocket.set(in.read() == -1);
                } catch (IOException ignored) {
                }
            });

            ClamAvHealthIndicator indicator = new ClamAvHealthIndicator(
                    createProperties(server.getLocalPort(), 1000, 1000));
            Health health = indicator.health();
            serverThread.join(2000);

            assertThat(health.getStatus()).isEqualTo(Status.DOWN);
            assertThat(health.getDetails().get("reason").toString()).contains("IOException");
            assertThat(clientClosedSocket.get()).isTrue();
        }
    }

    private Thread startDaemonThread(String name, Runnable task) {
        Thread thread = new Thread(task, name);
        thread.setDaemon(true);
        thread.start();
        return thread;
    }

    private ClamAvProperties createProperties(int port, int connectTimeoutMs, int readTimeoutMs) {
        ClamAvProperties properties = new ClamAvProperties();
        properties.setHost("127.0.0.1");
        properties.setPort(port);
        properties.setConnectTimeoutMs(connectTimeoutMs);
        properties.setReadTimeoutMs(readTimeoutMs);
        return properties;
    }

    private final class MockPingServer implements AutoCloseable {
        private final ServerSocket serverSocket;
        private final Thread workerThread;

        MockPingServer(String response) throws IOException {
            this.serverSocket = new ServerSocket(0, 5, InetAddress.getLoopbackAddress());
            this.workerThread = startDaemonThread("mock-clamd-ping", () -> {
                try (Socket client = serverSocket.accept();
                     DataInputStream in = new DataInputStream(client.getInputStream());
                     OutputStream out = client.getOutputStream()) {
                    byte[] cmd = new byte[6];
                    in.readFully(cmd);
                    if (!response.isEmpty()) {
                        out.write(response.getBytes(StandardCharsets.US_ASCII));
                        out.flush();
                    }
                } catch (IOException ignored) {
                }
            });
        }

        int port() {
            return serverSocket.getLocalPort();
        }

        @Override
        public void close() throws IOException, InterruptedException {
            serverSocket.close();
            workerThread.join(2000);
        }
    }
}
