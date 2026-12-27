package com.circleup.expense_service.service;

import com.circleup.expense_service.dto.ExpenseShareRequest;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

@Service
public class SplitCalculationService {

    public List<ExpenseShareRequest> calculateSplits(
            Long totalAmount,
            String splitType,
            List<ExpenseShareRequest> shares) {

        if (totalAmount == null || totalAmount <= 0) {
            throw new IllegalArgumentException("Amount must be positive");
        }

        if (splitType == null || splitType.isBlank()) {
            throw new IllegalArgumentException("Split type is required");
        }

        if (shares == null || shares.isEmpty()) {
            throw new IllegalArgumentException("At least one participant is required");
        }

        for (ExpenseShareRequest share : shares) {
            if (share == null) {
                throw new IllegalArgumentException("Share entry cannot be null");
            }
            if (share.getUserId() == null || share.getUserId().isBlank()) {
                throw new IllegalArgumentException("Participant user ID is required");
            }
        }

        return switch (splitType.trim().toUpperCase()) {
            case "EQUAL" -> calculateEqualSplit(totalAmount, shares);
            case "CUSTOM" -> calculateCustomSplit(totalAmount, shares);
            case "PERCENTAGE" -> calculatePercentageSplit(totalAmount, shares);
            default -> throw new IllegalArgumentException("Invalid split type");
        };
    }

    private List<ExpenseShareRequest> calculateEqualSplit(
            Long totalAmount,
            List<ExpenseShareRequest> shares) {

        long baseShare = totalAmount / shares.size();
        long remainder = totalAmount % shares.size();

        List<ExpenseShareRequest> result = new ArrayList<>();

        for (int i = 0; i < shares.size(); i++) {
            ExpenseShareRequest share = new ExpenseShareRequest();
            share.setUserId(shares.get(i).getUserId().trim());
            share.setShareMinor(baseShare + (i < remainder ? 1 : 0));
            result.add(share);
        }

        return result;
    }

    private List<ExpenseShareRequest> calculateCustomSplit(
            Long totalAmount,
            List<ExpenseShareRequest> shares) {

        long sum = 0;
        List<ExpenseShareRequest> result = new ArrayList<>();

        for (ExpenseShareRequest share : shares) {
            if (share.getShareMinor() == null || share.getShareMinor() < 0) {
                throw new IllegalArgumentException("Invalid custom share");
            }

            sum = safeAdd(
                    sum,
                    share.getShareMinor(),
                    "Custom shares total exceeds supported numeric limit"
            );

            ExpenseShareRequest normalized = new ExpenseShareRequest();
            normalized.setUserId(share.getUserId().trim());
            normalized.setShareMinor(share.getShareMinor());
            result.add(normalized);
        }

        if (sum != totalAmount) {
            throw new IllegalArgumentException(
                    "Custom shares must equal total expense amount");
        }

        return result;
    }

    private List<ExpenseShareRequest> calculatePercentageSplit(
            Long totalAmount,
            List<ExpenseShareRequest> shares) {

        int totalBasisPoints = 0;

        for (ExpenseShareRequest share : shares) {
            Integer percentage = share.getPercentageBasisPoints();

            if (percentage == null || percentage < 0 || percentage > 10000) {
                throw new IllegalArgumentException("Invalid percentage");
            }

            totalBasisPoints = safeAddInt(
                    totalBasisPoints,
                    percentage,
                    "Total percentage exceeds supported numeric limit"
            );
        }

        if (totalBasisPoints != 10000) {
            throw new IllegalArgumentException(
                    "Percentages must total 100%");
        }

        List<ExpenseShareRequest> result = new ArrayList<>();
        long allocated = 0;

        for (int i = 0; i < shares.size(); i++) {
            ExpenseShareRequest original = shares.get(i);

            long calculatedShare;

            if (i == shares.size() - 1) {
                calculatedShare = totalAmount - allocated;
            } else {
                calculatedShare = calculatePercentageShare(
                        totalAmount,
                        original.getPercentageBasisPoints()
                );

                allocated = safeAdd(
                        allocated,
                        calculatedShare,
                        "Percentage share total exceeds supported numeric limit"
                );
            }

            ExpenseShareRequest calculated = new ExpenseShareRequest();
            calculated.setUserId(original.getUserId().trim());
            calculated.setShareMinor(calculatedShare);
            calculated.setPercentageBasisPoints(
                    original.getPercentageBasisPoints());

            result.add(calculated);
        }

        return result;
    }

    private long calculatePercentageShare(long totalAmount, int basisPoints) {
        long quotient = totalAmount / 10000L;
        long remainder = totalAmount % 10000L;
        return (quotient * basisPoints) + ((remainder * basisPoints) / 10000L);
    }

    private long safeAdd(long a, long b, String overflowMessage) {
        try {
            return Math.addExact(a, b);
        } catch (ArithmeticException ex) {
            throw new IllegalArgumentException(overflowMessage);
        }
    }

    private int safeAddInt(int a, int b, String overflowMessage) {
        try {
            return Math.addExact(a, b);
        } catch (ArithmeticException ex) {
            throw new IllegalArgumentException(overflowMessage);
        }
    }
}