package com.circleup.expense_service.entity;

import jakarta.persistence.*;
import java.util.UUID;

@Entity
@Table(
        name = "expense_adjustment_shares",
        uniqueConstraints = {
                @UniqueConstraint(
                        name = "uq_expense_adjustment_share",
                        columnNames = {"adjustment_id", "user_id"}
                )
        }
)
public class ExpenseAdjustmentShare {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "adjustment_id", nullable = false)
    private UUID adjustmentId;

    @Column(name = "user_id", nullable = false, length = 100)
    private String userId;

    @Column(name = "share_delta_minor", nullable = false)
    private Long shareDeltaMinor;

    public ExpenseAdjustmentShare() {
    }

    public UUID getId() {
        return id;
    }

    public UUID getAdjustmentId() {
        return adjustmentId;
    }

    public void setAdjustmentId(UUID adjustmentId) {
        this.adjustmentId = adjustmentId;
    }

    public String getUserId() {
        return userId;
    }

    public void setUserId(String userId) {
        this.userId = userId;
    }

    public Long getShareDeltaMinor() {
        return shareDeltaMinor;
    }

    public void setShareDeltaMinor(Long shareDeltaMinor) {
        this.shareDeltaMinor = shareDeltaMinor;
    }
}
