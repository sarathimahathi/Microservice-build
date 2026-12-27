
package com.circleup.expense_service.controller;

import com.circleup.expense_service.dto.ApiErrorResponse;
import com.circleup.expense_service.dto.CreateExpenseAdjustmentRequest;
import com.circleup.expense_service.dto.CreateExpenseRequest;
import com.circleup.expense_service.dto.ExpenseAdjustmentResponse;
import com.circleup.expense_service.dto.ExpenseResponse;
import com.circleup.expense_service.service.ExpenseService;
import com.circleup.expense_service.service.IdempotencyService;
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
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Expenses", description = "Create, retrieve, adjust, and soft-cancel group expenses")
public class ExpenseController {

    private final ExpenseService expenseService;

    public ExpenseController(ExpenseService expenseService) {
        this.expenseService = expenseService;
    }

    @Operation(
            summary = "Create a group expense",
            description = "Creates an expense in a group using EQUAL, CUSTOM, or PERCENTAGE splits. Replays the persisted response when the same Idempotency-Key and payload are retried within the same group."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Expense created (or replayed from stored idempotent result)",
                    content = @Content(schema = @Schema(implementation = ExpenseResponse.class))),
            @ApiResponse(responseCode = "400", description = "Missing/invalid Idempotency-Key, validation error, malformed JSON, or invalid split totals",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = "Idempotency-Key was already used in this group with a different payload",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "500", description = "Unexpected internal error",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class)))
    })
    @PostMapping("/groups/{groupId}/expenses")
    public ResponseEntity<ExpenseResponse> createExpense(
            @Parameter(description = "Group identifier (1-100 chars)", example = "group-101")
            @PathVariable String groupId,
            @Parameter(in = ParameterIn.HEADER, name = "Idempotency-Key", required = true,
                    description = "Unique client-generated idempotency key (1-128 chars) scoped per group and operation",
                    example = "exp-8f1e6b3c-1a2b-4c5d-9e0f-1234567890ab")
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody CreateExpenseRequest request) {

        IdempotencyService.IdempotencyResult<ExpenseResponse> result =
                expenseService.createExpenseWithStatus(groupId, request, idempotencyKey);

        return ResponseEntity
                .status(result.statusCode())
                .body(result.body());
    }

    @Operation(summary = "List expenses in a group", description = "Returns all expenses (ACTIVE and CANCELLED) for a group ordered newest first.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Expenses retrieved",
                    content = @Content(array = @ArraySchema(schema = @Schema(implementation = ExpenseResponse.class)))),
            @ApiResponse(responseCode = "400", description = "Invalid or blank groupId",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class)))
    })
    @GetMapping("/groups/{groupId}/expenses")
    public List<ExpenseResponse> getExpensesByGroup(
            @Parameter(description = "Group identifier", example = "group-101")
            @PathVariable String groupId) {

        return expenseService.getExpensesByGroup(groupId);
    }

    @Operation(summary = "Get expense by ID", description = "Returns a single expense including its effective amount after adjustments.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Expense retrieved",
                    content = @Content(schema = @Schema(implementation = ExpenseResponse.class))),
            @ApiResponse(responseCode = "400", description = "Invalid expenseId UUID",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "Expense not found",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class)))
    })
    @GetMapping("/expenses/{expenseId}")
    public ExpenseResponse getExpenseById(
            @Parameter(description = "Expense UUID")
            @PathVariable UUID expenseId) {

        return expenseService.getExpenseById(expenseId);
    }

    @Operation(summary = "Cancel an active expense", description = "Marks an ACTIVE expense as CANCELLED without deleting financial history.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Expense cancelled",
                    content = @Content(schema = @Schema(implementation = ExpenseResponse.class))),
            @ApiResponse(responseCode = "400", description = "Invalid expenseId UUID",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "Expense not found",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = "Expense is already cancelled",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class)))
    })
    @PostMapping("/expenses/{expenseId}/cancel")
    public ExpenseResponse cancelExpense(
            @Parameter(description = "Expense UUID")
            @PathVariable UUID expenseId) {

        return expenseService.cancelExpense(expenseId);
    }

    @Operation(summary = "Add an adjustment to an active expense", description = "Records a non-zero adjustment and participant share deltas against an ACTIVE expense.")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Adjustment recorded",
                    content = @Content(schema = @Schema(implementation = ExpenseAdjustmentResponse.class))),
            @ApiResponse(responseCode = "400", description = "Validation error, non-participant user, mismatched share deltas, or negative resulting share",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "Expense not found",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = "Only active expenses can be adjusted",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class)))
    })
    @PostMapping("/expenses/{expenseId}/adjustments")
    @ResponseStatus(HttpStatus.CREATED)
    public ExpenseAdjustmentResponse createAdjustment(
            @Parameter(description = "Expense UUID")
            @PathVariable UUID expenseId,
            @Valid @RequestBody CreateExpenseAdjustmentRequest request) {

        return expenseService.createAdjustment(expenseId, request);
    }

    @Operation(summary = "List adjustments for an expense", description = "Returns all recorded adjustments for an expense ordered newest first.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Adjustments retrieved",
                    content = @Content(array = @ArraySchema(schema = @Schema(implementation = ExpenseAdjustmentResponse.class)))),
            @ApiResponse(responseCode = "400", description = "Invalid expenseId UUID",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "Expense not found",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class)))
    })
    @GetMapping("/expenses/{expenseId}/adjustments")
    public List<ExpenseAdjustmentResponse> getAdjustments(
            @Parameter(description = "Expense UUID")
            @PathVariable UUID expenseId) {

        return expenseService.getAdjustmentsByExpense(expenseId);
    }
}
