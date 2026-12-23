
package com.circleup.expense_service.controller;

import com.circleup.expense_service.dto.BalanceResponse;
import com.circleup.expense_service.service.BalanceService;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/groups")
public class BalanceController {

    private final BalanceService balanceService;

    public BalanceController(BalanceService balanceService) {
        this.balanceService = balanceService;
    }

    @GetMapping("/{groupId}/balances")
    public List<BalanceResponse> getGroupBalances(
            @PathVariable String groupId) {

        return balanceService.calculateGroupBalances(groupId);
    }
}
