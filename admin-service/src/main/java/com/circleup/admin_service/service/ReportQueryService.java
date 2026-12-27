package com.circleup.admin_service.service;

import com.circleup.admin_service.dto.ModerationActionResponse;
import com.circleup.admin_service.dto.PageResponse;
import com.circleup.admin_service.dto.ReportDetailResponse;
import com.circleup.admin_service.dto.ReportSummaryResponse;
import com.circleup.admin_service.entity.Report;
import com.circleup.admin_service.entity.ReportCategory;
import com.circleup.admin_service.entity.ReportPriority;
import com.circleup.admin_service.entity.ReportStatus;
import com.circleup.admin_service.entity.TargetType;
import com.circleup.admin_service.exception.ReportNotFoundException;
import com.circleup.admin_service.mapper.ModerationMapper;
import com.circleup.admin_service.repository.ModerationActionRepository;
import com.circleup.admin_service.repository.ReportRepository;
import jakarta.persistence.criteria.Predicate;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

@Service
@Transactional(readOnly = true)
public class ReportQueryService {

    private static final Set<String> ALLOWED_SORT_FIELDS = Set.of(
            "createdAt",
            "updatedAt",
            "priority",
            "status"
    );

    private final ReportRepository reportRepository;
    private final ModerationActionRepository moderationActionRepository;
    private final ModerationMapper mapper;

    public ReportQueryService(
            ReportRepository reportRepository,
            ModerationActionRepository moderationActionRepository,
            ModerationMapper mapper
    ) {
        this.reportRepository = reportRepository;
        this.moderationActionRepository = moderationActionRepository;
        this.mapper = mapper;
    }

    public PageResponse<ReportSummaryResponse> listReports(
            ReportStatus status,
            ReportCategory category,
            ReportPriority priority,
            TargetType targetType,
            String targetId,
            String assignedAdminId,
            Instant createdFrom,
            Instant createdTo,
            int page,
            int size,
            String sortBy,
            Sort.Direction direction
    ) {
        if (createdFrom != null && createdTo != null && createdFrom.isAfter(createdTo)) {
            throw new IllegalArgumentException("createdFrom must not be after createdTo");
        }

        String resolvedSortBy = StringUtils.hasText(sortBy) ? sortBy.trim() : "createdAt";
        if (!ALLOWED_SORT_FIELDS.contains(resolvedSortBy)) {
            throw new IllegalArgumentException("Unsupported sort field: " + resolvedSortBy);
        }
        Sort.Direction resolvedDirection = direction != null ? direction : Sort.Direction.DESC;
        Sort sort = Sort.by(
                new Sort.Order(resolvedDirection, resolvedSortBy),
                new Sort.Order(resolvedDirection, "id")
        );

        Pageable pageable = PaginationSupport.boundedPageable(page, size, sort);

        Specification<Report> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            if (category != null) {
                predicates.add(cb.equal(root.get("category"), category));
            }
            if (priority != null) {
                predicates.add(cb.equal(root.get("priority"), priority));
            }
            if (targetType != null) {
                predicates.add(cb.equal(root.get("targetType"), targetType));
            }
            if (StringUtils.hasText(targetId)) {
                predicates.add(cb.equal(root.get("targetId"), targetId.trim()));
            }
            if (StringUtils.hasText(assignedAdminId)) {
                predicates.add(cb.equal(root.get("assignedAdminId"), assignedAdminId.trim()));
            }
            if (createdFrom != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("createdAt"), createdFrom));
            }
            if (createdTo != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("createdAt"), createdTo));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };

        Page<ReportSummaryResponse> results = reportRepository.findAll(spec, pageable)
                .map(mapper::toSummaryResponse);
        return PageResponse.from(results);
    }

    public PageResponse<ReportSummaryResponse> listPendingQueue(int page, int size) {
        Pageable pageable = PaginationSupport.boundedPageable(page, size, Sort.unsorted());
        Page<ReportSummaryResponse> results = reportRepository.findPendingQueueOrdered(pageable)
                .map(mapper::toSummaryResponse);
        return PageResponse.from(results);
    }

    public ReportDetailResponse getReportDetails(UUID reportId) {
        Report report = reportRepository.findById(reportId)
                .orElseThrow(() -> new ReportNotFoundException(reportId));
        return mapper.toDetailResponse(report);
    }

    public PageResponse<ModerationActionResponse> getModerationHistory(UUID reportId, int page, int size) {
        if (!reportRepository.existsById(reportId)) {
            throw new ReportNotFoundException(reportId);
        }
        Pageable pageable = PaginationSupport.boundedPageable(page, size, Sort.unsorted());
        Page<ModerationActionResponse> results = moderationActionRepository
                .findByReport_IdOrderByCreatedAtAscIdAsc(reportId, pageable)
                .map(mapper::toActionResponse);
        return PageResponse.from(results);
    }
}
