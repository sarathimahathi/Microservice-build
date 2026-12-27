package com.circleup.expense_service.filter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class CorrelationIdFilterTest {

    private final CorrelationIdFilter filter = new CorrelationIdFilter();

    @Test
    void shouldPreserveValidIncomingCorrelationIdAndClearMdc() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Correlation-Id", "corr-abc-123");
        MockHttpServletResponse response = new MockHttpServletResponse();

        AtomicReference<String> mdcInsideChain = new AtomicReference<>();
        FilterChain chain = (req, res) -> mdcInsideChain.set(MDC.get(CorrelationIdFilter.MDC_KEY));

        filter.doFilter(request, response, chain);

        assertEquals("corr-abc-123", mdcInsideChain.get());
        assertEquals("corr-abc-123", response.getHeader("X-Correlation-Id"));
        assertNull(MDC.get(CorrelationIdFilter.MDC_KEY));
    }

    @Test
    void shouldReplaceInvalidCorrelationIdWithGeneratedUuid() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Correlation-Id", "invalid header\nwith spaces");
        MockHttpServletResponse response = new MockHttpServletResponse();

        AtomicReference<String> mdcInsideChain = new AtomicReference<>();
        FilterChain chain = (req, res) -> mdcInsideChain.set(MDC.get(CorrelationIdFilter.MDC_KEY));

        filter.doFilter(request, response, chain);

        assertNotNull(mdcInsideChain.get());
        assertDoesNotThrow(() -> UUID.fromString(mdcInsideChain.get()));
        assertEquals(mdcInsideChain.get(), response.getHeader("X-Correlation-Id"));
        assertNull(MDC.get(CorrelationIdFilter.MDC_KEY));
    }

    @Test
    void shouldClearMdcEvenWhenFilterChainThrows() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        FilterChain failingChain = (req, res) -> {
            assertNotNull(MDC.get(CorrelationIdFilter.MDC_KEY));
            throw new ServletException("Downstream error");
        };

        assertThrows(ServletException.class, () -> filter.doFilter(request, response, failingChain));
        assertNull(MDC.get(CorrelationIdFilter.MDC_KEY));
    }
}
