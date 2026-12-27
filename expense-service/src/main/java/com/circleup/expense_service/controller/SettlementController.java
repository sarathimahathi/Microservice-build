
package com.circleup.expense_service.controller;

import com.circleup.expense_service.dto.ApiErrorResponse;
import com.circleup.expense_service.dto.SettlementRequest;
import com.circleup.expense_service.dto.SettlementResponse;
import com.circleup.expense_service.service.IdempotencyService;
import com.circleup.expense_service.service.SettlementService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Settlements", description = "Record, list, and soft-cancel group settlements")
public class SettlementController {

    private final SettlementService settlementService;

    public SettlementController(SettlementService settlementService) {
        this.settlementService = settlementService;
    }

    @Operation(
            summary = "Record a settlement in a group",
            description = "Records a settlement payment between two users. Replays the persisted response when the same Idempotency-Key and payload are retried within the same group."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Settlement recorded (or replayed from stored idempotent result)",
                    content = @Content(schema = @Schema(implementation = SettlementResponse.class))),
            @ApiResponse(responseCode = "400", description = "Missing/invalid Idempotency-Key, validation error, same sender/receiver, or malformed JSON",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = "Idempotency-Key was already used in this group with a different payload",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "500", description = "Unexpected internal error",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class)))
    })
    @PostMapping("/groups/{groupId}/settlements")
    public ResponseEntity<SettlementResponse> createSettlement(
            @Parameter(description = "Group identifier (1-100 chars)", example = "group-101")
            @PathVariable String groupId,
            @Parameter(in = ParameterIn.HEADER, name = "Idempotency-Key", required = true,
                    description = "Unique client-generated idempotency key (1-128 chars) scoped per group and operation",
                    example = "set-7c2d9a4e-3f4a-4b5c-8d1e-0987654321ba")
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody SettlementRequest request) {

        IdempotencyService.IdempotencyResult<SettlementResponse> result =
                settlementService.createSettlementWithStatus(groupId, request, idempotencyKey);

        return ResponseEntity
                .status(result.statusCode())
                .body(result.body());
    }

    @Operation(summary = "List settlements in a group", description = "Returns all settlements (RECORDED and CANCELLED) for a group ordered newest first.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Settlements retrieved",
                    content = @Content(array = @ArraySchema(schema = @Schema(implementation = SettlementResponse.class)))),
            @ApiResponse(responseCode = "400", description = "Invalid or blank groupId",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class)))
    })
    @GetMapping("/groups/{groupId}/settlements")
    public List<SettlementResponse> getSettlements(
            @Parameter(description = "Group identifier", example = "group-101")
            @PathVariable String groupId) {

        return settlementService.getSettlementsByGroup(groupId);
    }

    @Operation(summary = "Cancel a recorded settlement", description = "Marks a RECORDED settlement as CANCELLED without deleting history.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Settlement cancelled",
                    content = @Content(schema = @Schema(implementation = SettlementResponse.class))),
            @ApiResponse(responseCode = "400", description = "Invalid settlementId UUID",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "Settlement not found",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = "Settlement is already cancelled or not in RECORDED status",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class)))
    })
    @PostMapping("/settlements/{settlementId}/cancel")
    public SettlementResponse cancelSettlement(
            @Parameter(description = "Settlement UUID")
            @PathVariable UUID settlementId) {

        return settlementService.cancelSettlement(settlementId);
    }
}
