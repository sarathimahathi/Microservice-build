package com.circleup.expense_service.service;

import com.circleup.expense_service.dto.CreateExpenseRequest;
import com.circleup.expense_service.dto.ExpenseShareRequest;
import com.circleup.expense_service.dto.SettlementRequest;
import com.circleup.expense_service.entity.IdempotencyRecord;
import com.circleup.expense_service.exception.IdempotencyConflictException;
import com.circleup.expense_service.repository.IdempotencyRecordRepository;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

@Service
public class IdempotencyService {

    public static final int MAX_KEY_LENGTH = 128;

    private final IdempotencyRecordRepository idempotencyRecordRepository;
    private final ObjectMapper objectMapper;

    public IdempotencyService(
            IdempotencyRecordRepository idempotencyRecordRepository,
            ObjectMapper objectMapper) {

        this.idempotencyRecordRepository = idempotencyRecordRepository;
        this.objectMapper = objectMapper;
    }

    public record IdempotencyResult<T>(int statusCode, T body) {
    }

    public static String expenseScope(String normalizedGroupId) {
        return "CREATE_EXPENSE:" + normalizedGroupId;
    }

    public static String settlementScope(String normalizedGroupId) {
        return "CREATE_SETTLEMENT:" + normalizedGroupId;
    }

    public String normalizeAndValidateKey(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new IllegalArgumentException("Idempotency-Key header is required");
        }

        String trimmed = idempotencyKey.trim();
        if (trimmed.length() > MAX_KEY_LENGTH) {
            throw new IllegalArgumentException(
                    "Idempotency-Key must not exceed " + MAX_KEY_LENGTH + " characters"
            );
        }

        return trimmed;
    }

    public String hashExpenseRequest(String normalizedGroupId, CreateExpenseRequest request) {
        Map<String, Object> canonical = new TreeMap<>();
        canonical.put("groupId", normalizedGroupId);
        canonical.put("payerUserId", trimOrNull(request.getPayerUserId()));
        canonical.put("description", trimOrNull(request.getDescription()));
        canonical.put("amountMinor", request.getAmountMinor());
        canonical.put("currency", upperTrimOrNull(request.getCurrency()));
        canonical.put("splitType", upperTrimOrNull(request.getSplitType()));

        List<Map<String, Object>> shares = new ArrayList<>();
        if (request.getShares() != null) {
            for (ExpenseShareRequest share : request.getShares()) {
                Map<String, Object> shareMap = new TreeMap<>();
                shareMap.put("userId", trimOrNull(share.getUserId()));
                shareMap.put("shareMinor", share.getShareMinor());
                shareMap.put("percentageBasisPoints", share.getPercentageBasisPoints());
                shares.add(shareMap);
            }
        }
        canonical.put("shares", shares);

        return hashCanonicalMap(canonical);
    }

    public String hashSettlementRequest(String normalizedGroupId, SettlementRequest request) {
        Map<String, Object> canonical = new TreeMap<>();
        canonical.put("groupId", normalizedGroupId);
        canonical.put("fromUserId", trimOrNull(request.getFromUserId()));
        canonical.put("toUserId", trimOrNull(request.getToUserId()));
        canonical.put("amountMinor", request.getAmountMinor());
        canonical.put("currency", upperTrimOrNull(request.getCurrency()));

        return hashCanonicalMap(canonical);
    }

    public <T> Optional<IdempotencyResult<T>> findReplayAfterLock(
            String normalizedKey,
            String scope,
            String requestHash,
            Class<T> responseType) {

        idempotencyRecordRepository.acquireTransactionLock(scope, normalizedKey);

        Optional<IdempotencyRecord> existingOpt =
                idempotencyRecordRepository.findByIdempotencyKeyAndEndpoint(normalizedKey, scope);

        if (existingOpt.isEmpty()) {
            return Optional.empty();
        }

        IdempotencyRecord existing = existingOpt.get();
        if (!existing.getRequestHash().equals(requestHash)) {
            throw new IdempotencyConflictException(
                    "Idempotency-Key was already used with a different request payload"
            );
        }

        T body = objectMapper.readValue(existing.getResponseBody(), responseType);
        return Optional.of(new IdempotencyResult<>(existing.getResponseStatus(), body));
    }

    public <T> IdempotencyResult<T> saveResponse(
            String normalizedKey,
            String scope,
            String requestHash,
            int statusCode,
            T response) {

        IdempotencyRecord record = new IdempotencyRecord();
        record.setIdempotencyKey(normalizedKey);
        record.setEndpoint(scope);
        record.setRequestHash(requestHash);
        record.setResponseStatus(statusCode);
        record.setResponseBody(objectMapper.writeValueAsString(response));

        idempotencyRecordRepository.save(record);
        return new IdempotencyResult<>(statusCode, response);
    }

    private String hashCanonicalMap(Map<String, Object> canonical) {
        String canonicalJson = objectMapper.writeValueAsString(canonical);
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashBytes = digest.digest(canonicalJson.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hashBytes);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm is unavailable", ex);
        }
    }

    private String trimOrNull(String value) {
        return value == null ? null : value.trim();
    }

    private String upperTrimOrNull(String value) {
        return value == null ? null : value.trim().toUpperCase();
    }
}
