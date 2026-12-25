package com.circleup.expense_service.controller;

import com.circleup.expense_service.dto.ApiErrorResponse;
import com.circleup.expense_service.dto.BalanceResponse;
import com.circleup.expense_service.dto.SettlementSuggestionResponse;
import com.circleup.expense_service.service.BalanceService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/groups")
@Tag(name = "Balances & Debt Simplification", description = "Compute net balances and simplified settlement suggestions for a group")
public class BalanceController {

    private final BalanceService balanceService;

    public BalanceController(BalanceService balanceService) {
        this.balanceService = balanceService;
    }

    @Operation(
            summary = "Calculate net group balances",
            description = "Computes net non-zero balances per user and currency using ACTIVE expenses, expense adjustments, and RECORDED settlements."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Balances computed",
                    content = @Content(array = @ArraySchema(schema = @Schema(implementation = BalanceResponse.class)))),
            @ApiResponse(responseCode = "400", description = "Invalid/blank groupId or arithmetic overflow",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class)))
    })
    @GetMapping("/{groupId}/balances")
    public List<BalanceResponse> getGroupBalances(
            @Parameter(description = "Group identifier", example = "group-101")
            @PathVariable String groupId) {

        return balanceService.calculateGroupBalances(groupId);
    }

    @Operation(
            summary = "Get simplified settlement suggestions",
            description = "Simplifies net group debts per currency into minimal transfer suggestions between debtors and creditors."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Suggestions computed",
                    content = @Content(array = @ArraySchema(schema = @Schema(implementation = SettlementSuggestionResponse.class)))),
            @ApiResponse(responseCode = "400", description = "Invalid/blank groupId or arithmetic overflow",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class)))
    })
    @GetMapping("/{groupId}/settlement-suggestions")
    public List<SettlementSuggestionResponse> getSettlementSuggestions(
            @Parameter(description = "Group identifier", example = "group-101")
            @PathVariable String groupId) {

        return balanceService.simplifyGroupDebts(groupId);
    }
}
