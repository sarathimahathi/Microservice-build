package com.circleup.media_service.service;

import com.circleup.media_service.config.ClamAvProperties;
import com.circleup.media_service.service.ClamAvScanResult.Outcome;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

class ClamAvScanServiceTest {

    @Test
    void rejectsInvalidConstructorArguments() {
        assertThatThrownBy(() -> new ClamAvScanService(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ClamAvProperties");

        ClamAvProperties zeroConcurrency = createProperties(3310, 1024, 3000, 0);
        assertThatThrownBy(() -> new ClamAvScanService(zeroConcurrency))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("max-concurrent-scans");

        ClamAvProperties negativeConcurrency = createProperties(3310, 1024, 3000, -1);
        assertThatThrownBy(() -> new ClamAvScanService(negativeConcurrency))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("max-concurrent-scans");

        assertThatThrownBy(() -> new ClamAvScanService(createProperties(3310, 1024, 3000, 2), null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("scanSemaphore");
    }

    @Test
    void scansCleanStreamAndVerifiesExactZinstreamFraming() throws Exception {
        byte[] payload = new byte[2500];
        for (int i = 0; i < payload.length; i++) {
            payload[i] = (byte) (i % 251);
        }

        List<Integer> receivedChunkLengths = new ArrayList<>();
        ByteArrayOutputStream reassembledPayload = new ByteArrayOutputStream();
        AtomicReference<String> receivedCommand = new AtomicReference<>();

        try (ServerSocket server = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
            Thread serverThread = startDaemonThread("clamav-test-framing", () -> {
                try (Socket client = server.accept();
                     DataInputStream in = new DataInputStream(client.getInputStream());
                     OutputStream out = client.getOutputStream()) {
                    byte[] cmd = new byte[10];
                    in.readFully(cmd);
                    receivedCommand.set(new String(cmd, StandardCharsets.US_ASCII));

                    while (true) {
                        int chunkLength = in.readInt();
                        receivedChunkLengths.add(chunkLength);
                        if (chunkLength == 0) {
                            break;
                        }
                        byte[] chunk = new byte[chunkLength];
                        in.readFully(chunk);
                        reassembledPayload.write(chunk);
                    }

                    out.write("stream: OK\0".getBytes(StandardCharsets.US_ASCII));
                    out.flush();
                } catch (IOException ignored) {
                }
            });

            ClamAvProperties properties = createProperties(server.getLocalPort(), 1024, 3000, 2);
            ClamAvScanService service = new ClamAvScanService(properties);

            ClamAvScanResult result = service.scan(new ByteArrayInputStream(payload));
            serverThread.join(3000);

            assertThat(result.isClean()).isTrue();
            assertThat(result.outcome()).isEqualTo(Outcome.CLEAN);
            assertThat(result.signature()).isNull();
            assertThat(result.errorMessage()).isNull();
            assertThat(receivedCommand.get()).isEqualTo("zINSTREAM\0");
            assertThat(receivedChunkLengths).containsExactly(1024, 1024, 452, 0);
            assertThat(reassembledPayload.toByteArray()).isEqualTo(payload);
            assertThat(service.availableScanPermits()).isEqualTo(2);
        }
    }

    @Test
    void acceptsExactTenMegabyteStreamAsClean() throws Exception {
        byte[] exactLimit = new byte[(int) ClamAvScanService.MAX_SCAN_SIZE_BYTES];
        Arrays.fill(exactLimit, (byte) 'M');
        AtomicLong receivedTotalBytes = new AtomicLong();

        try (ServerSocket server = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
            Thread serverThread = startDaemonThread("clamav-test-10mb", () -> {
                try (Socket client = server.accept();
                     DataInputStream in = new DataInputStream(client.getInputStream());
                     OutputStream out = client.getOutputStream()) {
                    byte[] cmd = new byte[10];
                    in.readFully(cmd);
                    byte[] drainBuf = new byte[65536];
                    while (true) {
                        int len = in.readInt();
                        if (len == 0) {
                            break;
                        }
                        int remaining = len;
                        while (remaining > 0) {
                            int r = in.read(drainBuf, 0, Math.min(drainBuf.length, remaining));
                            if (r == -1) {
                                break;
                            }
                            remaining -= r;
                            receivedTotalBytes.addAndGet(r);
                        }
                    }
                    out.write("stream: OK\0".getBytes(StandardCharsets.US_ASCII));
                    out.flush();
                } catch (IOException ignored) {
                }
            });

            ClamAvScanService service = new ClamAvScanService(createProperties(server.getLocalPort(), 32768, 5000, 2));
            ClamAvScanResult result = service.scan(new ByteArrayInputStream(exactLimit));
            serverThread.join(5000);

            assertThat(result.isClean()).isTrue();
            assertThat(receivedTotalBytes.get()).isEqualTo(ClamAvScanService.MAX_SCAN_SIZE_BYTES);
            assertThat(service.availableScanPermits()).isEqualTo(2);
        }
    }

    @Test
    void rejectsStreamsExceedingTenMegabyteMaximum() throws Exception {
        byte[] overLimit = new byte[(int) ClamAvScanService.MAX_SCAN_SIZE_BYTES + 1];
        Arrays.fill(overLimit, (byte) 'A');

        AtomicInteger serverSawZeroTerminator = new AtomicInteger(0);
        try (ServerSocket server = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
            Thread serverThread = startDaemonThread("clamav-test-over-10mb", () -> {
                try (Socket client = server.accept();
                     DataInputStream in = new DataInputStream(client.getInputStream())) {
                    byte[] cmd = new byte[10];
                    in.readFully(cmd);
                    while (true) {
                        int len = in.readInt();
                        if (len == 0) {
                            serverSawZeroTerminator.incrementAndGet();
                            break;
                        }
                        byte[] buf = new byte[len];
                        in.readFully(buf);
                    }
                } catch (IOException ignored) {
                }
            });

            ClamAvScanService service = new ClamAvScanService(createProperties(server.getLocalPort(), 32768, 3000, 2));
            ClamAvScanResult result = service.scan(new ByteArrayInputStream(overLimit));
            serverThread.join(3000);

            assertThat(result.isError()).isTrue();
            assertThat(result.isClean()).isFalse();
            assertThat(result.errorMessage()).contains("maximum allowed scan size");
            assertThat(serverSawZeroTerminator.get()).isZero();
            assertThat(service.availableScanPermits()).isEqualTo(2);
        }
    }

    @Test
    void scansCleanlyWithTransientZeroByteReadsAndPartialChunks() throws Exception {
        byte[] payload = "partial-and-zero-read-payload-1234567890".getBytes(StandardCharsets.US_ASCII);
        ByteArrayOutputStream reassembled = new ByteArrayOutputStream();

        try (ServerSocket server = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
            Thread serverThread = startDaemonThread("clamav-test-partial", () -> {
                try (Socket client = server.accept();
                     DataInputStream in = new DataInputStream(client.getInputStream());
                     OutputStream out = client.getOutputStream()) {
                    byte[] cmd = new byte[10];
                    in.readFully(cmd);
                    while (true) {
                        int len = in.readInt();
                        if (len == 0) {
                            break;
                        }
                        byte[] buf = new byte[len];
                        in.readFully(buf);
                        reassembled.write(buf);
                    }
                    out.write("stream: OK\0".getBytes(StandardCharsets.US_ASCII));
                    out.flush();
                } catch (IOException ignored) {
                }
            });

            InputStream flakyStream = new InputStream() {
                private int index = 0;
                private int initialZeroes = 2;
                private int midZeroes = 2;

                @Override
                public int read() {
                    return index >= payload.length ? -1 : (payload[index++] & 0xFF);
                }

                @Override
                public int read(byte[] b, int off, int len) {
                    if (len == 0) {
                        return 0;
                    }
                    if (index >= payload.length) {
                        return -1;
                    }
                    if (index == 0 && initialZeroes > 0) {
                        initialZeroes--;
                        return 0;
                    }
                    if (index >= 10 && midZeroes > 0) {
                        midZeroes--;
                        return 0;
                    }
                    int toCopy = Math.min(Math.min(len, 5), payload.length - index);
                    System.arraycopy(payload, index, b, off, toCopy);
                    index += toCopy;
                    return toCopy;
                }
            };

            ClamAvScanService service = new ClamAvScanService(createProperties(server.getLocalPort(), 1024, 3000, 2));
            ClamAvScanResult result = service.scan(flakyStream);
            serverThread.join(3000);

            assertThat(result.isClean()).isTrue();
            assertThat(reassembled.toByteArray()).isEqualTo(payload);
            assertThat(service.availableScanPermits()).isEqualTo(2);
        }
    }

    @Test
    void terminatesSafelyWithoutOpeningSocketWhenStreamRepeatedlyReturnsZero() throws Exception {
        int unusedPort = findUnusedLoopbackPort();
        AtomicInteger readCalls = new AtomicInteger();
        InputStream endlessZeroStream = new InputStream() {
            @Override
            public int read() {
                return 0;
            }

            @Override
            public int read(byte[] b, int off, int len) {
                readCalls.incrementAndGet();
                return 0;
            }
        };

        ClamAvScanService service = new ClamAvScanService(createProperties(unusedPort, 1024, 3000, 2));

        ClamAvScanResult result = assertTimeoutPreemptively(Duration.ofSeconds(2), () -> service.scan(endlessZeroStream));

        assertThat(result.isError()).isTrue();
        assertThat(result.isClean()).isFalse();
        assertThat(result.errorMessage()).contains("zero-byte reads");
        assertThat(readCalls.get()).isEqualTo(ClamAvScanService.MAX_CONSECUTIVE_ZERO_READS + 1);
        assertThat(service.availableScanPermits()).isEqualTo(2);
    }

    @Test
    void terminatesSafelyWhenStreamStallsMidStreamAfterFirstChunk() throws Exception {
        byte[] firstBytes = "initial-chunk".getBytes(StandardCharsets.US_ASCII);
        AtomicInteger midStallCalls = new AtomicInteger();

        try (ServerSocket server = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
            Thread serverThread = startDaemonThread("clamav-test-mid-stall", () -> {
                try (Socket client = server.accept();
                     DataInputStream in = new DataInputStream(client.getInputStream())) {
                    byte[] cmd = new byte[10];
                    in.readFully(cmd);
                    int firstLen = in.readInt();
                    byte[] buf = new byte[firstLen];
                    in.readFully(buf);
                } catch (IOException ignored) {
                }
            });

            InputStream stalledAfterFirstChunk = new InputStream() {
                private boolean sentFirst = false;

                @Override
                public int read() {
                    return 0;
                }

                @Override
                public int read(byte[] b, int off, int len) {
                    if (!sentFirst) {
                        sentFirst = true;
                        int toCopy = Math.min(len, firstBytes.length);
                        System.arraycopy(firstBytes, 0, b, off, toCopy);
                        return toCopy;
                    }
                    midStallCalls.incrementAndGet();
                    return 0;
                }
            };

            ClamAvScanService service = new ClamAvScanService(createProperties(server.getLocalPort(), 1024, 3000, 2));
            ClamAvScanResult result = assertTimeoutPreemptively(
                    Duration.ofSeconds(2),
                    () -> service.scan(stalledAfterFirstChunk)
            );
            serverThread.join(2000);

            assertThat(result.isError()).isTrue();
            assertThat(result.isClean()).isFalse();
            assertThat(result.errorMessage()).contains("zero-byte reads");
            assertThat(midStallCalls.get()).isEqualTo(ClamAvScanService.MAX_CONSECUTIVE_ZERO_READS + 1);
            assertThat(service.availableScanPermits()).isEqualTo(2);
        }
    }

    @Test
    void detectsInfectedStreamAndExtractsSignature() throws Exception {
        byte[] eicarLikeBytes = "fake-eicar-payload".getBytes(StandardCharsets.US_ASCII);

        try (MockClamdServer server = new MockClamdServer("stream: Eicar-Signature FOUND\0")) {
            ClamAvScanService service = new ClamAvScanService(createProperties(server.port(), 1024, 3000, 2));

            ClamAvScanResult result = service.scan(new ByteArrayInputStream(eicarLikeBytes));

            assertThat(result.isInfected()).isTrue();
            assertThat(result.outcome()).isEqualTo(Outcome.INFECTED);
            assertThat(result.signature()).isEqualTo("Eicar-Signature");
            assertThat(result.errorMessage()).isNull();
            assertThat(service.availableScanPermits()).isEqualTo(2);
        }
    }

    @Test
    void returnsErrorWhenClamdReportsErrorResponse() throws Exception {
        byte[] payload = "sample".getBytes(StandardCharsets.US_ASCII);

        try (MockClamdServer server = new MockClamdServer("stream: INSTREAM size limit exceeded. ERROR\0")) {
            ClamAvScanService service = new ClamAvScanService(createProperties(server.port(), 1024, 3000, 2));

            ClamAvScanResult result = service.scan(new ByteArrayInputStream(payload));

            assertThat(result.isError()).isTrue();
            assertThat(result.isClean()).isFalse();
            assertThat(result.errorMessage()).contains("INSTREAM size limit exceeded");
            assertThat(service.availableScanPermits()).isEqualTo(2);
        }
    }

    @Test
    void returnsErrorOnMalformedResponsesAndMissingNullTerminator() throws Exception {
        byte[] payload = "sample".getBytes(StandardCharsets.US_ASCII);

        for (String badResponse : List.of(
                "unexpected-garbage\0",
                "stream: OK",
                "stream: FOUND\0",
                ""
        )) {
            try (MockClamdServer server = new MockClamdServer(badResponse)) {
                ClamAvScanService service = new ClamAvScanService(createProperties(server.port(), 1024, 3000, 2));

                ClamAvScanResult result = service.scan(new ByteArrayInputStream(payload));

                assertThat(result.isError()).isTrue();
                assertThat(result.isClean()).isFalse();
                assertThat(service.availableScanPermits()).isEqualTo(2);
            }
        }
    }

    @Test
    void returnsErrorOnConnectionRefusalAndReleasesPermit() throws Exception {
        int unusedPort = findUnusedLoopbackPort();

        ClamAvScanService service = new ClamAvScanService(createProperties(unusedPort, 1024, 3000, 2));
        ClamAvScanResult result = service.scan(new ByteArrayInputStream("data".getBytes(StandardCharsets.US_ASCII)));

        assertThat(result.isError()).isTrue();
        assertThat(result.isClean()).isFalse();
        assertThat(result.errorMessage()).contains("ClamAV communication failed");
        assertThat(service.availableScanPermits()).isEqualTo(2);
    }

    @Test
    void returnsErrorOnReadTimeoutAndReleasesPermit() throws Exception {
        CountDownLatch serverHold = new CountDownLatch(1);
        try (ServerSocket server = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
            Thread serverThread = startDaemonThread("clamav-test-timeout", () -> {
                try (Socket client = server.accept();
                     DataInputStream in = new DataInputStream(client.getInputStream())) {
                    drainZinstream(in);
                    serverHold.await(3, TimeUnit.SECONDS);
                } catch (Exception ignored) {
                }
            });

            ClamAvScanService service = new ClamAvScanService(createProperties(server.getLocalPort(), 1024, 200, 2));
            ClamAvScanResult result = service.scan(new ByteArrayInputStream("data".getBytes(StandardCharsets.US_ASCII)));

            serverHold.countDown();
            serverThread.join(2000);

            assertThat(result.isError()).isTrue();
            assertThat(result.isClean()).isFalse();
            assertThat(result.errorMessage()).contains("timed out");
            assertThat(service.availableScanPermits()).isEqualTo(2);
        }
    }

    @Test
    void rejectsNullOrEmptyInputsWithoutOpeningSocket() throws Exception {
        int unusedPort = findUnusedLoopbackPort();
        ClamAvScanService service = new ClamAvScanService(createProperties(unusedPort, 1024, 3000, 2));

        assertThatThrownBy(() -> service.scan(null)).isInstanceOf(IllegalArgumentException.class);

        ClamAvScanResult emptyResult = service.scan(new ByteArrayInputStream(new byte[0]));
        assertThat(emptyResult.isError()).isTrue();
        assertThat(emptyResult.isClean()).isFalse();
        assertThat(emptyResult.errorMessage()).contains("empty");
        assertThat(service.availableScanPermits()).isEqualTo(2);
    }

    @Test
    void returnsErrorAndPreservesInterruptStatusWhenSemaphoreInterrupted() {
        Semaphore exhaustedSemaphore = new Semaphore(0, true);
        ClamAvScanService service = new ClamAvScanService(
                createProperties(3310, 1024, 3000, 1),
                exhaustedSemaphore
        );

        Thread.currentThread().interrupt();
        try {
            ClamAvScanResult result = service.scan(new ByteArrayInputStream("data".getBytes(StandardCharsets.US_ASCII)));

            assertThat(result.isError()).isTrue();
            assertThat(result.isClean()).isFalse();
            assertThat(result.errorMessage()).contains("interrupted");
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
            assertThat(service.availableScanPermits()).isZero();
        } finally {
            Thread.interrupted(); // clear interrupt flag before finishing test
        }
    }

    @Test
    void boundsConcurrentScansWithProductionConstructorAndReleasesPermits() throws Exception {
        byte[] payload = "concurrent-scan-payload".getBytes(StandardCharsets.US_ASCII);
        CountDownLatch twoConnected = new CountDownLatch(2);
        CountDownLatch releaseServer = new CountDownLatch(1);
        AtomicInteger activeConnections = new AtomicInteger();
        AtomicInteger maxConcurrentConnections = new AtomicInteger();

        try (ServerSocket server = new ServerSocket(0, 10, InetAddress.getLoopbackAddress());
             ExecutorService serverWorkers = Executors.newFixedThreadPool(4);
             ExecutorService clientWorkers = Executors.newFixedThreadPool(4)) {

            Thread acceptLoop = startDaemonThread("clamav-test-concurrency", () -> {
                for (int i = 0; i < 4; i++) {
                    try {
                        Socket client = server.accept();
                        serverWorkers.submit(() -> {
                            int current = activeConnections.incrementAndGet();
                            maxConcurrentConnections.accumulateAndGet(current, Math::max);
                            twoConnected.countDown();
                            try (Socket s = client;
                                 DataInputStream in = new DataInputStream(s.getInputStream());
                                 OutputStream out = s.getOutputStream()) {
                                drainZinstream(in);
                                releaseServer.await(5, TimeUnit.SECONDS);
                                out.write("stream: OK\0".getBytes(StandardCharsets.US_ASCII));
                                out.flush();
                            } catch (Exception ignored) {
                            } finally {
                                activeConnections.decrementAndGet();
                            }
                        });
                    } catch (IOException ignored) {
                        break;
                    }
                }
            });

            ClamAvProperties properties = createProperties(server.getLocalPort(), 1024, 5000, 2);
            ClamAvScanService service = new ClamAvScanService(properties);

            List<Callable<ClamAvScanResult>> tasks = List.of(
                    () -> service.scan(new ByteArrayInputStream(payload)),
                    () -> service.scan(new ByteArrayInputStream(payload)),
                    () -> service.scan(new ByteArrayInputStream(payload)),
                    () -> service.scan(new ByteArrayInputStream(payload))
            );

            List<Future<ClamAvScanResult>> futures = new ArrayList<>();
            for (Callable<ClamAvScanResult> task : tasks) {
                futures.add(clientWorkers.submit(task));
            }

            assertThat(twoConnected.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(maxConcurrentConnections.get()).isEqualTo(2);
            assertThat(service.availableScanPermits()).isZero();

            releaseServer.countDown();
            for (Future<ClamAvScanResult> future : futures) {
                assertThat(future.get(5, TimeUnit.SECONDS).isClean()).isTrue();
            }
            acceptLoop.join(3000);

            assertThat(maxConcurrentConnections.get()).isEqualTo(2);
            assertThat(service.availableScanPermits()).isEqualTo(2);
        }
    }

    private int findUnusedLoopbackPort() throws IOException {
        try (ServerSocket temp = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return temp.getLocalPort();
        }
    }

    private Thread startDaemonThread(String name, Runnable task) {
        Thread thread = new Thread(task, name);
        thread.setDaemon(true);
        thread.start();
        return thread;
    }

    private void drainZinstream(DataInputStream in) throws IOException {
        byte[] cmd = new byte[10];
        in.readFully(cmd);
        while (true) {
            int len = in.readInt();
            if (len == 0) {
                break;
            }
            byte[] chunk = new byte[len];
            in.readFully(chunk);
        }
    }

    private ClamAvProperties createProperties(int port, int chunkSizeBytes, int readTimeoutMs, int maxConcurrentScans) {
        ClamAvProperties properties = new ClamAvProperties();
        properties.setHost("127.0.0.1");
        properties.setPort(port);
        properties.setConnectTimeoutMs(2000);
        properties.setReadTimeoutMs(readTimeoutMs);
        properties.setChunkSizeBytes(chunkSizeBytes);
        properties.setMaxConcurrentScans(maxConcurrentScans);
        return properties;
    }

    private final class MockClamdServer implements AutoCloseable {
        private final ServerSocket serverSocket;
        private final Thread workerThread;

        MockClamdServer(String response) throws IOException {
            this.serverSocket = new ServerSocket(0, 5, InetAddress.getLoopbackAddress());
            this.workerThread = startDaemonThread("mock-clamd-server", () -> {
                try (Socket client = serverSocket.accept();
                     DataInputStream in = new DataInputStream(client.getInputStream());
                     OutputStream out = client.getOutputStream()) {
                    drainZinstream(in);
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
