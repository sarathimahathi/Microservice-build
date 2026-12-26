import assert from 'node:assert/strict';
import test from 'node:test';
import {
  formatEvidenceEntries,
  formatModerationActionLabel,
  isSelfModerationCandidate,
  summarizeAuditPage,
  summarizeModerationPage,
} from '../src/features/admin/adminUiModel';
import type {
  AdminAuditLogResponse,
  PageResponse,
  ReportSummaryResponse,
} from '../src/types/admin';

test('summarizeModerationPage computes accurate totals and page breakdowns without fabricating counts', () => {
  const page: PageResponse<ReportSummaryResponse> = {
    page: 0,
    size: 20,
    totalElements: 4,
    totalPages: 1,
    first: true,
    last: true,
    content: [
      {
        id: 'r1',
        reporterUserId: 'u1',
        targetType: 'MEDIA',
        targetId: 'm1',
        targetOwnerId: 'u2',
        category: 'SPAM',
        status: 'PENDING',
        priority: 'HIGH',
        assignedAdminId: null,
        resolvedByAdminId: null,
        resolvedAt: null,
        version: 0,
        createdAt: '2026-12-26T10:00:00.000Z',
        updatedAt: '2026-12-26T10:00:00.000Z',
      },
      {
        id: 'r2',
        reporterUserId: 'u1',
        targetType: 'EXPENSE',
        targetId: 'e1',
        targetOwnerId: 'u2',
        category: 'FRAUD',
        status: 'UNDER_REVIEW',
        priority: 'URGENT',
        assignedAdminId: 'mod1',
        resolvedByAdminId: null,
        resolvedAt: null,
        version: 1,
        createdAt: '2026-12-26T11:00:00.000Z',
        updatedAt: '2026-12-26T11:10:00.000Z',
      },
      {
        id: 'r3',
        reporterUserId: 'u1',
        targetType: 'MEDIA',
        targetId: 'm2',
        targetOwnerId: 'u3',
        category: 'OTHER',
        status: 'APPROVED',
        priority: 'NORMAL',
        assignedAdminId: 'mod1',
        resolvedByAdminId: 'mod1',
        resolvedAt: '2026-12-26T12:00:00.000Z',
        version: 2,
        createdAt: '2026-12-26T09:00:00.000Z',
        updatedAt: '2026-12-26T12:00:00.000Z',
      },
      {
        id: 'r4',
        reporterUserId: 'u4',
        targetType: 'GROUP',
        targetId: 'g1',
        targetOwnerId: null,
        category: 'HARASSMENT',
        status: 'DISMISSED',
        priority: 'LOW',
        assignedAdminId: 'admin1',
        resolvedByAdminId: 'admin1',
        resolvedAt: '2026-12-26T12:30:00.000Z',
        version: 1,
        createdAt: '2026-12-26T08:00:00.000Z',
        updatedAt: '2026-12-26T12:30:00.000Z',
      },
    ],
  };

  const summary = summarizeModerationPage(page);
  assert.equal(summary.totalMatching, 4);
  assert.equal(summary.pageItemCount, 4);
  assert.equal(summary.pendingOnPage, 1);
  assert.equal(summary.underReviewOnPage, 1);
  assert.equal(summary.resolvedOnPage, 2);
});

test('summarizeAuditPage counts actors and events accurately', () => {
  const auditPage: PageResponse<AdminAuditLogResponse> = {
    page: 0,
    size: 20,
    totalElements: 2,
    totalPages: 1,
    first: true,
    last: true,
    content: [
      {
        id: 'a1',
        actorId: 'dev-user-alice',
        actorRoles: 'ADMIN',
        eventType: 'REPORT_CREATED',
        entityType: 'REPORT',
        entityId: 'r1',
        correlationId: 'c1',
        beforeState: null,
        afterState: { status: 'PENDING' },
        createdAt: '2026-12-26T10:00:00.000Z',
      },
      {
        id: 'a2',
        actorId: 'dev-user-alice',
        actorRoles: 'ADMIN',
        eventType: 'MODERATION_DECISION_RECORDED',
        entityType: 'REPORT',
        entityId: 'r1',
        correlationId: 'c2',
        beforeState: { status: 'UNDER_REVIEW' },
        afterState: { status: 'APPROVED' },
        createdAt: '2026-12-26T10:05:00.000Z',
      },
    ],
  };

  const summary = summarizeAuditPage(auditPage);
  assert.equal(summary.totalMatching, 2);
  assert.equal(summary.uniqueActorsOnPage, 1);
  assert.equal(summary.uniqueEventsOnPage, 2);
});

test('isSelfModerationCandidate, formatModerationActionLabel, and formatEvidenceEntries behave accurately', () => {
  assert.equal(
    isSelfModerationCandidate({ reporterUserId: 'alice', targetOwnerId: 'bob' }, 'alice'),
    true,
  );
  assert.equal(
    isSelfModerationCandidate({ reporterUserId: 'bob', targetOwnerId: 'alice' }, 'alice'),
    true,
  );
  assert.equal(
    isSelfModerationCandidate({ reporterUserId: 'bob', targetOwnerId: 'carol' }, 'alice'),
    false,
  );
  assert.equal(formatModerationActionLabel('START_REVIEW'), 'Claimed for Review');
  assert.equal(formatModerationActionLabel('APPROVE_REPORT'), 'Approved Report');
  assert.deepEqual(formatEvidenceEntries({ filename: 'pic.png', count: 2, deleted: false }), [
    { key: 'filename', value: 'pic.png' },
    { key: 'count', value: '2' },
    { key: 'deleted', value: 'false' },
  ]);
  assert.deepEqual(formatEvidenceEntries(null), []);
});
