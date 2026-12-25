package com.circleup.admin_service.repository;

import com.circleup.admin_service.entity.Report;
import com.circleup.admin_service.entity.ReportStatus;
import com.circleup.admin_service.entity.TargetType;
import java.util.Collection;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;

public interface ReportRepository extends JpaRepository<Report, UUID>, JpaSpecificationExecutor<Report> {

    @Query("""
            SELECT r FROM Report r
            WHERE r.status = com.circleup.admin_service.entity.ReportStatus.PENDING
            ORDER BY
                CASE r.priority
                    WHEN com.circleup.admin_service.entity.ReportPriority.URGENT THEN 0
                    WHEN com.circleup.admin_service.entity.ReportPriority.HIGH THEN 1
                    WHEN com.circleup.admin_service.entity.ReportPriority.NORMAL THEN 2
                    WHEN com.circleup.admin_service.entity.ReportPriority.LOW THEN 3
                    ELSE 4
                END ASC,
                r.createdAt ASC,
                r.id ASC
            """)
    Page<Report> findPendingQueueOrdered(Pageable pageable);

    Page<Report> findByStatus(ReportStatus status, Pageable pageable);

    Page<Report> findByTargetTypeAndTargetIdOrderByCreatedAtDesc(
            TargetType targetType,
            String targetId,
            Pageable pageable
    );

    Page<Report> findByReporterUserIdOrderByCreatedAtDesc(String reporterUserId, Pageable pageable);

    Page<Report> findByAssignedAdminIdAndStatus(
            String assignedAdminId,
            ReportStatus status,
            Pageable pageable
    );

    boolean existsByReporterUserIdAndTargetTypeAndTargetIdAndStatusIn(
            String reporterUserId,
            TargetType targetType,
            String targetId,
            Collection<ReportStatus> statuses
    );
}
