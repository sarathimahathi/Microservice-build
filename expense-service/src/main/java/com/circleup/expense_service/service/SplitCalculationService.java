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

        if (shares == null || shares.isEmpty()) {
            throw new IllegalArgumentException("At least one participant is required");
        }

        return switch (splitType.toUpperCase()) {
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
            share.setUserId(shares.get(i).getUserId());
            share.setShareMinor(baseShare + (i < remainder ? 1 : 0));
            result.add(share);
        }

        return result;
    }

    private List<ExpenseShareRequest> calculateCustomSplit(
            Long totalAmount,
            List<ExpenseShareRequest> shares) {

        long sum = 0;

        for (ExpenseShareRequest share : shares) {
            if (share.getShareMinor() == null || share.getShareMinor() < 0) {
                throw new IllegalArgumentException("Invalid custom share");
            }

            sum = Math.addExact(sum, share.getShareMinor());
        }

        if (sum != totalAmount) {
            throw new IllegalArgumentException(
                    "Custom shares must equal total expense amount");
        }

        return shares;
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

            totalBasisPoints = Math.addExact(totalBasisPoints, percentage);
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
                calculatedShare = Math.multiplyExact(
                        totalAmount,
                        original.getPercentageBasisPoints()
                ) / 10000;

                allocated += calculatedShare;
            }

            ExpenseShareRequest calculated = new ExpenseShareRequest();
            calculated.setUserId(original.getUserId());
            calculated.setShareMinor(calculatedShare);
            calculated.setPercentageBasisPoints(
                    original.getPercentageBasisPoints());

            result.add(calculated);
        }

        return result;
    }
}