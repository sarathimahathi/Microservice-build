
package com.circleup.expense_service.controller;

import com.circleup.expense_service.dto.CreateExpenseAdjustmentRequest;
import com.circleup.expense_service.dto.CreateExpenseRequest;
import com.circleup.expense_service.dto.ExpenseAdjustmentResponse;
import com.circleup.expense_service.dto.ExpenseResponse;
import com.circleup.expense_service.service.ExpenseService;
import com.circleup.expense_service.service.IdempotencyService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class ExpenseController {

    private final ExpenseService expenseService;

    public ExpenseController(ExpenseService expenseService) {
        this.expenseService = expenseService;
    }

    @PostMapping("/groups/{groupId}/expenses")
    public ResponseEntity<ExpenseResponse> createExpense(
            @PathVariable String groupId,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody CreateExpenseRequest request) {

        IdempotencyService.IdempotencyResult<ExpenseResponse> result =
                expenseService.createExpenseWithStatus(groupId, request, idempotencyKey);

        return ResponseEntity
                .status(result.statusCode())
                .body(result.body());
    }

    @GetMapping("/groups/{groupId}/expenses")
    public List<ExpenseResponse> getExpensesByGroup(
            @PathVariable String groupId) {

        return expenseService.getExpensesByGroup(groupId);
    }

    @GetMapping("/expenses/{expenseId}")
    public ExpenseResponse getExpenseById(
            @PathVariable UUID expenseId) {

        return expenseService.getExpenseById(expenseId);
    }

    @PostMapping("/expenses/{expenseId}/cancel")
    public ExpenseResponse cancelExpense(
            @PathVariable UUID expenseId) {

        return expenseService.cancelExpense(expenseId);
    }

    @PostMapping("/expenses/{expenseId}/adjustments")
    @ResponseStatus(HttpStatus.CREATED)
    public ExpenseAdjustmentResponse createAdjustment(
            @PathVariable UUID expenseId,
            @Valid @RequestBody CreateExpenseAdjustmentRequest request) {

        return expenseService.createAdjustment(expenseId, request);
    }

    @GetMapping("/expenses/{expenseId}/adjustments")
    public List<ExpenseAdjustmentResponse> getAdjustments(
            @PathVariable UUID expenseId) {

        return expenseService.getAdjustmentsByExpense(expenseId);
    }
}
