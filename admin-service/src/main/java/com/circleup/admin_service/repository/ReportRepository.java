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

public interface ReportRepository extends JpaRepository<Report, UUID>, JpaSpecificationExecutor<Report> {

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
