
package com.circleup.expense_service.controller;

import com.circleup.expense_service.dto.CreateExpenseRequest;
import com.circleup.expense_service.dto.ExpenseResponse;
import com.circleup.expense_service.service.ExpenseService;
import org.springframework.http.HttpStatus;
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
    @ResponseStatus(HttpStatus.CREATED)
    public ExpenseResponse createExpense(
            @PathVariable String groupId,
            @RequestBody CreateExpenseRequest request) {

        return expenseService.createExpense(groupId, request);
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
}
