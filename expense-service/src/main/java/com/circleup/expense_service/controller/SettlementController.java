
package com.circleup.expense_service.controller;

import com.circleup.expense_service.dto.SettlementRequest;
import com.circleup.expense_service.dto.SettlementResponse;
import com.circleup.expense_service.service.IdempotencyService;
import com.circleup.expense_service.service.SettlementService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class SettlementController {

    private final SettlementService settlementService;

    public SettlementController(SettlementService settlementService) {
        this.settlementService = settlementService;
    }

    @PostMapping("/groups/{groupId}/settlements")
    public ResponseEntity<SettlementResponse> createSettlement(
            @PathVariable String groupId,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody SettlementRequest request) {

        IdempotencyService.IdempotencyResult<SettlementResponse> result =
                settlementService.createSettlementWithStatus(groupId, request, idempotencyKey);

        return ResponseEntity
                .status(result.statusCode())
                .body(result.body());
    }

    @GetMapping("/groups/{groupId}/settlements")
    public List<SettlementResponse> getSettlements(
            @PathVariable String groupId) {

        return settlementService.getSettlementsByGroup(groupId);
    }

    @PostMapping("/settlements/{settlementId}/cancel")
    public SettlementResponse cancelSettlement(
            @PathVariable UUID settlementId) {

        return settlementService.cancelSettlement(settlementId);
    }
}
