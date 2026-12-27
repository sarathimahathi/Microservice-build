package com.circleup.media_service.config;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CorrelationIdFilterTest {

    private final CorrelationIdFilter filter = new CorrelationIdFilter();

    @AfterEach
    void ensureCleanMdc() {
        MDC.clear();
    }

    @Test
    void extractsValidXRequestIdAndCleansUpMdcAfterRequest() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/media/1/complete");
        request.addHeader("X-Request-Id", "  gateway-req-9876  ");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> observedDuringFilter = new AtomicReference<>();

        MockFilterChain chain = new MockFilterChain() {
            @Override
            public void doFilter(jakarta.servlet.ServletRequest req, jakarta.servlet.ServletResponse res) {
                observedDuringFilter.set(MDC.get(CorrelationIdSupport.MDC_KEY));
            }
        };

        filter.doFilter(request, response, chain);

        assertThat(observedDuringFilter.get()).isEqualTo("gateway-req-9876");
        assertThat(response.getHeader("X-Correlation-Id")).isEqualTo("gateway-req-9876");
        assertThat(MDC.get(CorrelationIdSupport.MDC_KEY)).isNull();
    }

    @Test
    void prefersXCorrelationIdOverXRequestIdWhenBothValid() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/groups/g1/media");
        request.addHeader("X-Correlation-Id", "corr-abc-123");
        request.addHeader("X-Request-Id", "req-fallback-999");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, new MockFilterChain());

        assertThat(response.getHeader("X-Correlation-Id")).isEqualTo("corr-abc-123");
        assertThat(MDC.get(CorrelationIdSupport.MDC_KEY)).isNull();
    }

    @Test
    void generatesUuidWhenHeadersAbsentInvalidOrOversized() throws Exception {
        // Missing headers -> valid UUID
        MockHttpServletRequest noHeaderReq = new MockHttpServletRequest("GET", "/api/v1/groups/g1/media");
        MockHttpServletResponse noHeaderRes = new MockHttpServletResponse();
        filter.doFilter(noHeaderReq, noHeaderRes, new MockFilterChain());
        assertThat(UUID.fromString(noHeaderRes.getHeader("X-Correlation-Id"))).isNotNull();

        // Oversized (>100 chars) & invalid characters rejected -> fresh UUID
        MockHttpServletRequest badReq = new MockHttpServletRequest("GET", "/api/v1/groups/g1/media");
        badReq.addHeader("X-Correlation-Id", "c".repeat(101));
        badReq.addHeader("X-Request-Id", "bad\r\nid with spaces <script>");
        MockHttpServletResponse badRes = new MockHttpServletResponse();
        filter.doFilter(badReq, badRes, new MockFilterChain());

        String resolved = badRes.getHeader("X-Correlation-Id");
        assertThat(resolved).hasSizeLessThanOrEqualTo(CorrelationIdSupport.MAX_LENGTH);
        assertThat(UUID.fromString(resolved)).isNotNull();
        assertThat(MDC.get(CorrelationIdSupport.MDC_KEY)).isNull();
    }

    @Test
    void cleansUpMdcEvenWhenDownstreamFilterThrowsAndScopesAsyncWorkerThreads() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/media/1/complete");
        request.addHeader("X-Correlation-Id", "corr-error-path");
        MockHttpServletResponse response = new MockHttpServletResponse();

        MockFilterChain failingChain = new MockFilterChain() {
            @Override
            public void doFilter(jakarta.servlet.ServletRequest req, jakarta.servlet.ServletResponse res) {
                throw new IllegalStateException("Downstream error");
            }
        };

        assertThatThrownBy(() -> filter.doFilter(request, response, failingChain))
                .isInstanceOf(IllegalStateException.class);
        assertThat(MDC.get(CorrelationIdSupport.MDC_KEY)).isNull();

        // Async worker scope isolates correlation IDs and restores empty MDC afterwards
        MDC.put(CorrelationIdSupport.MDC_KEY, "stale-worker-value");
        try (CorrelationIdSupport.Scope ignored = CorrelationIdSupport.openMdcScope("task-corr-1")) {
            assertThat(MDC.get(CorrelationIdSupport.MDC_KEY)).isEqualTo("task-corr-1");
        }
        assertThat(MDC.get(CorrelationIdSupport.MDC_KEY)).isEqualTo("stale-worker-value");

        try (CorrelationIdSupport.Scope ignored = CorrelationIdSupport.openMdcScope(null)) {
            assertThat(MDC.get(CorrelationIdSupport.MDC_KEY)).isNull();
        }
        assertThat(MDC.get(CorrelationIdSupport.MDC_KEY)).isEqualTo("stale-worker-value");
    }
}
