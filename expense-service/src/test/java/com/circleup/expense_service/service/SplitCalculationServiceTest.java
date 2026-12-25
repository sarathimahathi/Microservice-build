package com.circleup.expense_service.service;

import com.circleup.expense_service.dto.ExpenseShareRequest;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SplitCalculationServiceTest {

    private final SplitCalculationService service = new SplitCalculationService();

    @Test
    void shouldCalculateEqualSplitWithRemainderAndNullShareMinor() {
        List<ExpenseShareRequest> result = service.calculateSplits(
                100L,
                "EQUAL",
                List.of(share(" user-1 ", null, null),
                        share("user-2", null, null),
                        share("user-3", null, null))
        );

        assertEquals(3, result.size());
        assertEquals("user-1", result.get(0).getUserId());
        assertEquals(34L, result.get(0).getShareMinor());
        assertEquals(33L, result.get(1).getShareMinor());
        assertEquals(33L, result.get(2).getShareMinor());
    }

    @Test
    void shouldCalculateCustomSplit() {
        List<ExpenseShareRequest> result = service.calculateSplits(
                1000L,
                "CUSTOM",
                List.of(share("user-1", 700L, null), share("user-2", 300L, null))
        );

        assertEquals(700L, result.get(0).getShareMinor());
        assertEquals(300L, result.get(1).getShareMinor());
    }

    @Test
    void shouldCalculatePercentageSplitWithNullShareMinor() {
        List<ExpenseShareRequest> result = service.calculateSplits(
                101L,
                "PERCENTAGE",
                List.of(share("user-1", null, 5000), share("user-2", null, 5000))
        );

        assertEquals(50L, result.get(0).getShareMinor());
        assertEquals(51L, result.get(1).getShareMinor());
    }

    @Test
    void shouldRejectNegativeAndZeroTotalAmounts() {
        List<ExpenseShareRequest> shares = List.of(share("user-1", null, null));

        assertThrows(IllegalArgumentException.class,
                () -> service.calculateSplits(0L, "EQUAL", shares));
        assertThrows(IllegalArgumentException.class,
                () -> service.calculateSplits(-500L, "EQUAL", shares));
    }

    @Test
    void shouldRejectNullAndInvalidSplitType() {
        List<ExpenseShareRequest> shares = List.of(share("user-1", null, null));

        IllegalArgumentException nullEx = assertThrows(
                IllegalArgumentException.class,
                () -> service.calculateSplits(100L, null, shares)
        );
        assertEquals("Split type is required", nullEx.getMessage());

        IllegalArgumentException invalidEx = assertThrows(
                IllegalArgumentException.class,
                () -> service.calculateSplits(100L, "WEIGHTED", shares)
        );
        assertEquals("Invalid split type", invalidEx.getMessage());
    }

    @Test
    void shouldRejectNullShareEntryInsideList() {
        List<ExpenseShareRequest> shares = Arrays.asList(share("user-1", null, null), null);

        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> service.calculateSplits(100L, "EQUAL", shares)
        );
        assertEquals("Share entry cannot be null", ex.getMessage());
    }

    @Test
    void shouldRejectInvalidPercentages() {
        assertThrows(IllegalArgumentException.class,
                () -> service.calculateSplits(
                        1000L,
                        "PERCENTAGE",
                        List.of(share("user-1", null, 6000), share("user-2", null, 3000))
                ));

        assertThrows(IllegalArgumentException.class,
                () -> service.calculateSplits(
                        1000L,
                        "PERCENTAGE",
                        List.of(share("user-1", null, -100), share("user-2", null, 10100))
                ));

        assertThrows(IllegalArgumentException.class,
                () -> service.calculateSplits(
                        1000L,
                        "PERCENTAGE",
                        List.of(share("user-1", null, null))
                ));
    }

    @Test
    void shouldCalculateLongMaxValueFiftyFiftyPercentageSplitWithoutOverflow() {
        List<ExpenseShareRequest> result = service.calculateSplits(
                Long.MAX_VALUE,
                "PERCENTAGE",
                List.of(share("user-1", null, 5000), share("user-2", null, 5000))
        );

        assertEquals(2, result.size());
        assertEquals(Long.MAX_VALUE / 2, result.get(0).getShareMinor());
        assertEquals(Long.MAX_VALUE - (Long.MAX_VALUE / 2), result.get(1).getShareMinor());
        assertEquals(Long.MAX_VALUE, Math.addExact(result.get(0).getShareMinor(), result.get(1).getShareMinor()));
    }

    @Test
    void shouldConvertCustomArithmeticOverflowToValidationError() {
        IllegalArgumentException customOverflow = assertThrows(
                IllegalArgumentException.class,
                () -> service.calculateSplits(
                        Long.MAX_VALUE,
                        "CUSTOM",
                        List.of(share("user-1", Long.MAX_VALUE, null), share("user-2", 1L, null))
                )
        );
        assertEquals("Custom shares total exceeds supported numeric limit", customOverflow.getMessage());
    }

    private ExpenseShareRequest share(String userId, Long shareMinor, Integer basisPoints) {
        ExpenseShareRequest request = new ExpenseShareRequest();
        request.setUserId(userId);
        request.setShareMinor(shareMinor);
        request.setPercentageBasisPoints(basisPoints);
        return request;
    }
}
