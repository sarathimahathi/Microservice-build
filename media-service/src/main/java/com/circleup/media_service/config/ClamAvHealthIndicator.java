package com.circleup.media_service.config;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;

/**
 * Spring Boot Actuator health indicator verifying ClamAV ({@code clamd}) availability
 * using the {@code zPING} command without exposing host/network details or sensitive data.
 */
@Component("clamav")
@EnableConfigurationProperties(ClamAvProperties.class)
public class ClamAvHealthIndicator implements HealthIndicator {

    static final int MAX_RESPONSE_BYTES = 1024;
    private static final byte[] ZPING_COMMAND = "zPING\0".getBytes(StandardCharsets.US_ASCII);

    private final ClamAvProperties clamAvProperties;

    public ClamAvHealthIndicator(ClamAvProperties clamAvProperties) {
        if (clamAvProperties == null) {
            throw new IllegalArgumentException("ClamAvProperties must not be null");
        }
        this.clamAvProperties = clamAvProperties;
    }

    @Override
    public Health health() {
        try (Socket socket = new Socket()) {
            socket.connect(
                    new InetSocketAddress(clamAvProperties.getHost(), clamAvProperties.getPort()),
                    clamAvProperties.getConnectTimeoutMs()
            );
            socket.setSoTimeout(clamAvProperties.getReadTimeoutMs());

            OutputStream out = socket.getOutputStream();
            out.write(ZPING_COMMAND);
            out.flush();

            String response = readNullTerminatedResponse(socket.getInputStream());
            if ("PONG".equals(response)) {
                return Health.up()
                        .withDetail("status", "PONG")
                        .build();
            }

            return Health.down()
                    .withDetail("reason", "Unexpected ClamAV ping response")
                    .build();
        } catch (SocketTimeoutException ex) {
            return Health.down()
                    .withDetail("reason", "ClamAV ping timed out")
                    .build();
        } catch (Exception ex) {
            return Health.down()
                    .withDetail("reason", "ClamAV is unreachable (" + ex.getClass().getSimpleName() + ")")
                    .build();
        }
    }

    private String readNullTerminatedResponse(InputStream socketInput) throws IOException {
        ByteArrayOutputStream responseBytes = new ByteArrayOutputStream(16);
        int b;
        boolean foundNullTerminator = false;

        while ((b = socketInput.read()) != -1) {
            if (b == 0) {
                foundNullTerminator = true;
                break;
            }
            if (responseBytes.size() >= MAX_RESPONSE_BYTES) {
                throw new IOException("ClamAV ping response exceeded maximum allowed length");
            }
            responseBytes.write(b);
        }

        if (!foundNullTerminator) {
            throw new IOException("ClamAV ping response terminated without null byte");
        }
        return responseBytes.toString(StandardCharsets.US_ASCII).trim();
    }
}
