package com.circleup.media_service.service;

import com.circleup.media_service.config.ClamAvProperties;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Semaphore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;

/**
 * Streams media bytes to ClamAV ({@code clamd}) over TCP using the {@code zINSTREAM} protocol.
 * Never treats scanner errors, timeouts, or connection failures as clean.
 */
@Service
@EnableConfigurationProperties(ClamAvProperties.class)
public class ClamAvScanService {

    public static final long MAX_SCAN_SIZE_BYTES = 10L * 1024L * 1024L; // 10 MB
    public static final int MAX_CONSECUTIVE_ZERO_READS = 5;

    private static final Logger log = LoggerFactory.getLogger(ClamAvScanService.class);
    private static final byte[] ZINSTREAM_COMMAND = "zINSTREAM\0".getBytes(StandardCharsets.US_ASCII);
    private static final int MAX_RESPONSE_BYTES = 4096;
    private static final String STREAM_PREFIX = "stream:";

    private final ClamAvProperties properties;
    private final Semaphore scanSemaphore;

    @Autowired
    public ClamAvScanService(ClamAvProperties properties) {
        this(properties, createSemaphore(properties));
    }

    ClamAvScanService(ClamAvProperties properties, Semaphore scanSemaphore) {
        if (properties == null) {
            throw new IllegalArgumentException("ClamAvProperties must not be null");
        }
        if (scanSemaphore == null) {
            throw new IllegalArgumentException("scanSemaphore must not be null");
        }
        this.properties = properties;
        this.scanSemaphore = scanSemaphore;
    }

    private static Semaphore createSemaphore(ClamAvProperties properties) {
        if (properties == null) {
            throw new IllegalArgumentException("ClamAvProperties must not be null");
        }
        if (properties.getMaxConcurrentScans() < 1) {
            throw new IllegalArgumentException("clamav.max-concurrent-scans must be at least 1");
        }
        return new Semaphore(properties.getMaxConcurrentScans(), true);
    }

    /**
     * Scans the provided stream via {@code clamd} {@code zINSTREAM}.
     * Callers retain ownership of closing {@code inputStream}.
     */
    public ClamAvScanResult scan(InputStream inputStream) {
        if (inputStream == null) {
            throw new IllegalArgumentException("Scan inputStream must not be null");
        }

        long startNanos = System.nanoTime();
        try {
            scanSemaphore.acquire();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return ClamAvScanResult.error(
                    "Malware scan was interrupted while waiting for a scanner slot",
                    elapsedMs(startNanos)
            );
        }

        try {
            return executeScan(inputStream, startNanos);
        } finally {
            scanSemaphore.release();
        }
    }

    int availableScanPermits() {
        return scanSemaphore.availablePermits();
    }

    private ClamAvScanResult executeScan(InputStream inputStream, long startNanos) {
        byte[] chunkBuffer = new byte[properties.getChunkSizeBytes()];
        int firstRead;
        try {
            firstRead = readNextNonZeroChunk(inputStream, chunkBuffer);
        } catch (StreamReadException ex) {
            return ClamAvScanResult.error(ex.getMessage(), elapsedMs(startNanos));
        } catch (IOException ex) {
            return ClamAvScanResult.error(
                    "Failed to read input stream: " + ex.getClass().getSimpleName(),
                    elapsedMs(startNanos)
            );
        }

        if (firstRead == -1) {
            return ClamAvScanResult.error("Cannot scan an empty stream", elapsedMs(startNanos));
        }
        if (firstRead > MAX_SCAN_SIZE_BYTES) {
            log.warn("Aborted ClamAV scan before connecting: stream exceeded max allowed {} bytes", MAX_SCAN_SIZE_BYTES);
            return ClamAvScanResult.error(
                    "Stream exceeds maximum allowed scan size of " + MAX_SCAN_SIZE_BYTES + " bytes",
                    elapsedMs(startNanos)
            );
        }

        try (Socket socket = new Socket()) {
            socket.connect(
                    new InetSocketAddress(properties.getHost(), properties.getPort()),
                    properties.getConnectTimeoutMs()
            );
            socket.setSoTimeout(properties.getReadTimeoutMs());

            DataOutputStream out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
            out.write(ZINSTREAM_COMMAND);
            out.writeInt(firstRead);
            out.write(chunkBuffer, 0, firstRead);

            long totalBytes = firstRead;
            while (true) {
                int read = readNextNonZeroChunk(inputStream, chunkBuffer);
                if (read == -1) {
                    break;
                }

                totalBytes += read;
                if (totalBytes > MAX_SCAN_SIZE_BYTES) {
                    log.warn("Aborted ClamAV scan: stream exceeded max allowed {} bytes", MAX_SCAN_SIZE_BYTES);
                    return ClamAvScanResult.error(
                            "Stream exceeds maximum allowed scan size of " + MAX_SCAN_SIZE_BYTES + " bytes",
                            elapsedMs(startNanos)
                    );
                }

                out.writeInt(read);
                out.write(chunkBuffer, 0, read);
            }

            out.writeInt(0);
            out.flush();

            String response = readNullTerminatedResponse(socket.getInputStream());
            long durationMs = elapsedMs(startNanos);
            ClamAvScanResult result = parseResponse(response, durationMs);
            logScanOutcome(totalBytes, result);
            return result;
        } catch (StreamReadException ex) {
            long durationMs = elapsedMs(startNanos);
            log.warn("ClamAV scan aborted due to invalid input stream ({} ms): {}", durationMs, ex.getMessage());
            return ClamAvScanResult.error(ex.getMessage(), durationMs);
        } catch (SocketTimeoutException ex) {
            long durationMs = elapsedMs(startNanos);
            log.warn("ClamAV scan timed out after {} ms", durationMs);
            return ClamAvScanResult.error("ClamAV scan timed out", durationMs);
        } catch (IOException ex) {
            long durationMs = elapsedMs(startNanos);
            log.warn("ClamAV scan failed with {}: {}", ex.getClass().getSimpleName(), durationMs);
            return ClamAvScanResult.error(
                    "ClamAV communication failed: " + ex.getClass().getSimpleName(),
                    durationMs
            );
        }
    }

    private int readNextNonZeroChunk(InputStream inputStream, byte[] chunkBuffer)
            throws IOException, StreamReadException {
        int consecutiveZeroReads = 0;
        while (true) {
            int read = inputStream.read(chunkBuffer, 0, chunkBuffer.length);
            if (read > 0) {
                return read;
            }
            if (read == -1) {
                return -1;
            }
            if (read < -1) {
                throw new StreamReadException("Input stream returned invalid read length: " + read);
            }
            consecutiveZeroReads++;
            if (consecutiveZeroReads > MAX_CONSECUTIVE_ZERO_READS) {
                throw new StreamReadException("Input stream stalled with repeated zero-byte reads");
            }
            Thread.onSpinWait();
        }
    }

    private String readNullTerminatedResponse(InputStream socketInput) throws IOException {
        ByteArrayOutputStream responseBytes = new ByteArrayOutputStream(64);
        int b;
        boolean foundNullTerminator = false;

        while ((b = socketInput.read()) != -1) {
            if (b == 0) {
                foundNullTerminator = true;
                break;
            }
            if (responseBytes.size() >= MAX_RESPONSE_BYTES) {
                throw new IOException("ClamAV response exceeded maximum allowed length");
            }
            responseBytes.write(b);
        }

        if (!foundNullTerminator) {
            throw new IOException("ClamAV response terminated without null byte");
        }
        return responseBytes.toString(StandardCharsets.US_ASCII).trim();
    }

    private ClamAvScanResult parseResponse(String response, long durationMs) {
        if (response == null || response.isBlank() || !response.startsWith(STREAM_PREFIX)) {
            return ClamAvScanResult.error("Malformed ClamAV response", durationMs);
        }

        String body = response.substring(STREAM_PREFIX.length()).trim();
        if ("OK".equals(body)) {
            return ClamAvScanResult.clean(durationMs);
        }
        if (body.endsWith(" FOUND")) {
            String signature = body.substring(0, body.length() - " FOUND".length()).trim();
            if (signature.isEmpty()) {
                return ClamAvScanResult.error("Malformed ClamAV FOUND response missing signature", durationMs);
            }
            return ClamAvScanResult.infected(signature, durationMs);
        }
        if (body.endsWith(" ERROR")) {
            String detail = body.substring(0, body.length() - " ERROR".length()).trim();
            return ClamAvScanResult.error(
                    detail.isEmpty() ? "ClamAV reported an unspecified ERROR" : "ClamAV error: " + detail,
                    durationMs
            );
        }

        return ClamAvScanResult.error("Unrecognized ClamAV response status", durationMs);
    }

    private void logScanOutcome(long totalBytes, ClamAvScanResult result) {
        switch (result.outcome()) {
            case CLEAN -> log.info("ClamAV scan CLEAN ({} bytes, {} ms)", totalBytes, result.durationMs());
            case INFECTED -> log.warn("ClamAV scan INFECTED (signature={}, {} bytes, {} ms)",
                    result.signature(), totalBytes, result.durationMs());
            case ERROR -> log.warn("ClamAV scan ERROR ({} bytes, {} ms): {}",
                    totalBytes, result.durationMs(), result.errorMessage());
        }
    }

    private long elapsedMs(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000L;
    }

    private static final class StreamReadException extends Exception {
        StreamReadException(String message) {
            super(message);
        }
    }
}
