package com.circleup.admin_service.repository;

import com.circleup.admin_service.entity.AdminAuditLog;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.TypedQuery;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Repository;
import org.springframework.util.StringUtils;

/**
 * Read-only criteria query repository for {@link AdminAuditLog} filtering,
 * avoiding {@code JpaSpecificationExecutor}'s update/delete methods on the
 * append-only {@link AdminAuditLogRepository}.
 */
@Repository
public class AdminAuditLogFilterRepository {

    @PersistenceContext
    private EntityManager entityManager;

    public Page<AdminAuditLog> findFiltered(
            String actorId,
            String eventType,
            String entityType,
            UUID entityId,
            Instant createdFrom,
            Instant createdTo,
            Pageable pageable
    ) {
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();

        CriteriaQuery<AdminAuditLog> dataQuery = cb.createQuery(AdminAuditLog.class);
        Root<AdminAuditLog> root = dataQuery.from(AdminAuditLog.class);
        List<Predicate> dataPredicates = buildPredicates(
                cb, root, actorId, eventType, entityType, entityId, createdFrom, createdTo
        );
        dataQuery.where(dataPredicates.toArray(Predicate[]::new));
        dataQuery.orderBy(cb.desc(root.get("createdAt")), cb.desc(root.get("id")));

        TypedQuery<AdminAuditLog> typedQuery = entityManager.createQuery(dataQuery);
        typedQuery.setFirstResult((int) pageable.getOffset());
        typedQuery.setMaxResults(pageable.getPageSize());
        List<AdminAuditLog> content = typedQuery.getResultList();

        CriteriaQuery<Long> countQuery = cb.createQuery(Long.class);
        Root<AdminAuditLog> countRoot = countQuery.from(AdminAuditLog.class);
        List<Predicate> countPredicates = buildPredicates(
                cb, countRoot, actorId, eventType, entityType, entityId, createdFrom, createdTo
        );
        countQuery.select(cb.count(countRoot));
        countQuery.where(countPredicates.toArray(Predicate[]::new));
        long total = entityManager.createQuery(countQuery).getSingleResult();

        return new PageImpl<>(content, pageable, total);
    }

    private static List<Predicate> buildPredicates(
            CriteriaBuilder cb,
            Root<AdminAuditLog> root,
            String actorId,
            String eventType,
            String entityType,
            UUID entityId,
            Instant createdFrom,
            Instant createdTo
    ) {
        List<Predicate> predicates = new ArrayList<>();
        if (StringUtils.hasText(actorId)) {
            predicates.add(cb.equal(root.get("actorId"), actorId.trim()));
        }
        if (StringUtils.hasText(eventType)) {
            predicates.add(cb.equal(root.get("eventType"), eventType.trim()));
        }
        if (StringUtils.hasText(entityType)) {
            predicates.add(cb.equal(root.get("entityType"), entityType.trim()));
        }
        if (entityId != null) {
            predicates.add(cb.equal(root.get("entityId"), entityId));
        }
        if (createdFrom != null) {
            predicates.add(cb.greaterThanOrEqualTo(root.get("createdAt"), createdFrom));
        }
        if (createdTo != null) {
            predicates.add(cb.lessThanOrEqualTo(root.get("createdAt"), createdTo));
        }
        return predicates;
    }
}
