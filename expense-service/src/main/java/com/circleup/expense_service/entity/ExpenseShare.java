package com.circleup.expense_service.entity;

import jakarta.persistence.*;
import java.util.UUID;

@Entity
@Table(
        name = "expense_shares",
        uniqueConstraints = {
                @UniqueConstraint(
                        name = "uq_expense_share",
                        columnNames = {"expense_id", "user_id"}
                )
        }
)
public class ExpenseShare {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "expense_id", nullable = false)
    private UUID expenseId;

    @Column(name = "user_id", nullable = false, length = 100)
    private String userId;

    @Column(name = "share_minor", nullable = false)
    private Long shareMinor;

    @Column(name = "split_type", nullable = false, length = 20)
    private String splitType;

    @Column(name = "percentage_basis_points")
    private Integer percentageBasisPoints;

    public ExpenseShare() {}

    public UUID getId() {
        return id;
    }

    public UUID getExpenseId() {
        return expenseId;
    }

    public void setExpenseId(UUID expenseId) {
        this.expenseId = expenseId;
    }

    public String getUserId() {
        return userId;
    }

    public void setUserId(String userId) {
        this.userId = userId;
    }

    public Long getShareMinor() {
        return shareMinor;
    }

    public void setShareMinor(Long shareMinor) {
        this.shareMinor = shareMinor;
    }

    public String getSplitType() {
        return splitType;
    }

    public void setSplitType(String splitType) {
        this.splitType = splitType;
    }

    public Integer getPercentageBasisPoints() {
        return percentageBasisPoints;
    }

    public void setPercentageBasisPoints(Integer percentageBasisPoints) {
        this.percentageBasisPoints = percentageBasisPoints;
    }
}