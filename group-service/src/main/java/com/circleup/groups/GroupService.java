package com.circleup.groups;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class GroupService {
    private final GroupRepository repository;
    private final Dependencies dependencies;
    private final Clock clock;
    private final Duration lifetime;
    private final SecureRandom secureRandom = new SecureRandom();

    GroupService(GroupRepository repository, Dependencies dependencies, Clock clock,
                 @Value("${group.invitation-lifetime}") Duration lifetime) {
        if (lifetime.isZero() || lifetime.isNegative() || lifetime.compareTo(Duration.ofDays(7)) > 0) {
            throw new IllegalStateException("Set a positive invitation lifetime of at most 7 days");
        }
        this.repository = repository;
        this.dependencies = dependencies;
        this.clock = clock;
        this.lifetime = lifetime;
    }

    record Actor(UUID id, UUID securityEpoch) {}
    record GroupView(UUID groupId, String name, UUID ownerId, String role, Instant createdAt) {}
    record MemberView(UUID userId, String role, Instant joinedAt) {}
    record GroupDetail(UUID groupId, String name, UUID ownerId, String role, Instant createdAt,
                       List<MemberView> members, boolean forming, int minimumMembers) {}
    record InviteView(UUID invitationId, UUID groupId, String channel, String token, Instant expiresAt,
                      String state) {}
    record DecisionView(UUID groupId, String invitationStatus, String membershipStatus, UUID membershipId) {}
    record MembershipView(UUID userId, boolean active, UUID membershipId, String region, String organization) {}

    @Transactional
    GroupView create(Actor actor, String name) {
        var identity = authenticate(actor);
        UUID caller = identity.id();
        // Scope is global until the project defines a trusted organization/region assignment.
        requireEligible(identity, dependencies.policy(null, null));
        var group = new GroupRepository.Group(UUID.randomUUID(), name.strip(), caller, null, null, clock.instant());
        repository.create(group, UUID.randomUUID());
        return view(group, caller);
    }

    @Transactional(readOnly = true)
    List<GroupView> list(Actor actor, int page, int size) {
        UUID caller = authenticate(actor).id();
        return repository.list(caller, size, (long) page * size).stream()
            .map(group -> view(group, caller)).toList();
    }

    @Transactional(readOnly = true)
    GroupDetail detail(Actor actor, UUID groupId) {
        UUID caller = authenticate(actor).id();
        var group = group(groupId, false);
        requireMembership(groupId, caller);
        var members = repository.activeMembers(groupId).stream()
            .map(m -> new MemberView(m.userId(), role(group, m.userId()), m.joinedAt())).toList();
        int minimum = dependencies.policy(group.region(), group.organization()).minGroupSize();
        return new GroupDetail(group.id(), group.name(), group.ownerId(), role(group, caller), group.createdAt(),
            members, members.size() < minimum, minimum);
    }

    @Transactional
    InviteView invite(Actor actor, UUID groupId, String channel, String email, String phone) {
        UUID caller = authenticate(actor).id();
        var group = group(groupId, true);
        requireOwner(group, caller);
        var policy = dependencies.policy(group.region(), group.organization());
        ensureCapacity(groupId, policy);

        String method = channel == null ? "LINK" : channel.trim().toUpperCase(Locale.ROOT);
        UUID target = switch (method) {
            case "LINK" -> {
                if (email != null || phone != null) throw incompatibleTarget();
                yield null;
            }
            case "EMAIL" -> {
                if (phone != null || email == null || !email.strip().matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")) {
                    throw incompatibleTarget();
                }
                yield validRecipient(method, email.strip().toLowerCase(Locale.ROOT), groupId, policy);
            }
            case "PHONE" -> {
                if (email != null || phone == null || !phone.strip().matches("^\\+[1-9][0-9]{6,14}$")) {
                    throw incompatibleTarget();
                }
                yield validRecipient(method, phone.strip(), groupId, policy);
            }
            default -> throw GroupProblem.badRequest("invalid_invitation_channel", "Use LINK, EMAIL, or PHONE.");
        };

        var value = new byte[32];
        secureRandom.nextBytes(value);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(value);
        var issuedAt = clock.instant();
        var invitation = new GroupRepository.Invitation(hash(token), UUID.randomUUID(), groupId, target, method,
            caller, issuedAt, issuedAt.plus(lifetime), "PENDING", null);
        repository.invite(invitation);
        return new InviteView(invitation.id(), groupId, method, token, invitation.expiresAt(), invitation.state());
    }

    private UUID validRecipient(String channel, String destination, UUID groupId, Dependencies.Policy policy) {
        var recipient = dependencies.findRecipient(channel, destination);
        if (repository.member(groupId, recipient.id()).filter(GroupRepository.Membership::active).isPresent()) {
            throw GroupProblem.conflict("already_member", "The recipient is already in this group.");
        }
        requireEligible(recipient, policy);
        return recipient.id();
    }

    @Transactional
    DecisionView decide(Actor actor, String rawToken, boolean accept) {
        var identity = authenticate(actor);
        UUID caller = identity.id();
        if (!rawToken.matches("[A-Za-z0-9_-]{43}")) throw missingInvite();
        var tokenHash = hash(rawToken);
        var before = repository.invitation(tokenHash).orElseThrow(GroupService::missingInvite);
        var group = group(before.groupId(), true);
        // Read again after the lock: a concurrent request may have decided the invitation.
        var invitation = repository.invitation(tokenHash).orElseThrow(GroupService::missingInvite);
        if (invitation.targetId() != null && !invitation.targetId().equals(caller)) throw missingInvite();

        String state = accept ? "ACCEPTED" : "DECLINED";
        var record = repository.member(group.id(), caller);
        var membership = record.filter(GroupRepository.Membership::active);
        if (state.equals(invitation.state()) && caller.equals(invitation.actor())) {
            if (accept && membership.isEmpty()) {
                throw GroupProblem.conflict("membership_ended", "This invitation cannot restore an ended membership.");
            }
            return decision(group.id(), state, membership.orElse(null));
        }
        if ("REVOKED".equals(invitation.state())) throw expiredInvite();
        if (!"PENDING".equals(invitation.state())) {
            if (!caller.equals(invitation.actor())) throw missingInvite();
            throw GroupProblem.conflict("invitation_already_used", "The invitation has already been used.");
        }

        var now = clock.instant();
        boolean preRevocation = record.map(GroupRepository.Membership::revokedAt)
            .filter(endedAt -> !invitation.issuedAt().isAfter(endedAt)).isPresent();
        if (!now.isBefore(invitation.expiresAt()) || !group.ownerId().equals(invitation.issuer()) || preRevocation) {
            throw expiredInvite();
        }
        if (accept) {
            var policy = dependencies.policy(group.region(), group.organization());
            requireEligible(identity, policy);
            if (membership.isPresent()) {
                throw GroupProblem.conflict("already_member", "This account is already in the group.");
            }
            ensureCapacity(group.id(), policy);
            repository.activate(group.id(), caller, UUID.randomUUID(), now);
            membership = repository.member(group.id(), caller);
        }
        repository.finish(invitation, state, caller, now);
        return decision(group.id(), state, membership.orElse(null));
    }

    @Transactional
    void remove(Actor actor, UUID groupId, UUID target) {
        UUID caller = authenticate(actor).id();
        var group = group(groupId, true);
        requireOwner(group, caller);
        if (target.equals(group.ownerId())) throw ownerCannotLeave();
        if (!repository.deactivate(groupId, target, clock.instant())) throw missingGroup();
    }

    @Transactional
    void leave(Actor actor, UUID groupId) {
        UUID caller = authenticate(actor).id();
        var group = group(groupId, true);
        if (caller.equals(group.ownerId())) throw ownerCannotLeave();
        if (!repository.deactivate(groupId, caller, clock.instant())) throw missingGroup();
    }

    @Transactional
    GroupView transfer(Actor actor, UUID groupId, UUID newOwner) {
        UUID caller = authenticate(actor).id();
        var group = group(groupId, true);
        requireOwner(group, caller);
        requireMembership(groupId, newOwner);
        if (caller.equals(newOwner)) return view(group, caller);
        var newIdentity = dependencies.activeUser(newOwner);
        requireEligible(newIdentity, dependencies.policy(group.region(), group.organization()));
        repository.transfer(groupId, newOwner);
        repository.revokePending(groupId, clock.instant());
        return view(group(groupId, false), caller);
    }

    MembershipView membership(UUID groupId, UUID userId) {
        var group = group(groupId, false);
        var member = repository.member(groupId, userId).filter(GroupRepository.Membership::active);
        return new MembershipView(userId, member.isPresent(), member.map(GroupRepository.Membership::membershipId)
            .orElse(null), group.region(), group.organization());
    }

    List<MembershipView> memberships(UUID groupId) {
        var group = group(groupId, false);
        return repository.activeMembers(groupId).stream()
            .map(m -> new MembershipView(m.userId(), true, m.membershipId(), group.region(), group.organization()))
            .toList();
    }

    private Dependencies.Identity authenticate(Actor actor) {
        var user = dependencies.activeUser(actor.id());
        if (!actor.securityEpoch().equals(user.securityEpoch())) {
            throw GroupProblem.unauthorized();
        }
        return user;
    }

    private GroupRepository.Group group(UUID groupId, boolean lock) {
        return repository.group(groupId, lock).orElseThrow(GroupService::missingGroup);
    }

    private void requireMembership(UUID group, UUID caller) {
        if (repository.member(group, caller).filter(GroupRepository.Membership::active).isEmpty()) throw missingGroup();
    }

    private void requireOwner(GroupRepository.Group group, UUID caller) {
        requireMembership(group.id(), caller);
        if (!group.ownerId().equals(caller)) {
            throw GroupProblem.forbidden("owner_required", "Only the group owner can do that.");
        }
    }

    private void requireEligible(Dependencies.Identity identity, Dependencies.Policy policy) {
        LocalDate today = LocalDate.now(clock);
        LocalDate dob = identity.dateOfBirth();
        if (dob == null || dob.isAfter(today)) {
            throw GroupProblem.forbidden("group_age_ineligible", "This account does not meet the group age policy.");
        }
        long age = ChronoUnit.YEARS.between(dob, today);
        if (age < policy.minJoinAge() || age > policy.maxJoinAge()) {
            throw GroupProblem.forbidden("group_age_ineligible", "This account does not meet the group age policy.");
        }
    }

    private void ensureCapacity(UUID group, Dependencies.Policy policy) {
        // A forming group grows toward the minimum while always respecting the maximum.
        if (repository.countActive(group) >= policy.maxGroupSize()) {
            throw GroupProblem.conflict("group_full", "The group is at its current policy limit.");
        }
    }

    private static GroupView view(GroupRepository.Group group, UUID caller) {
        return new GroupView(group.id(), group.name(), group.ownerId(), role(group, caller), group.createdAt());
    }

    private static String role(GroupRepository.Group group, UUID caller) {
        return group.ownerId().equals(caller) ? "OWNER" : "MEMBER";
    }

    private static DecisionView decision(UUID groupId, String state, GroupRepository.Membership membership) {
        return new DecisionView(groupId, state, membership == null ? "inactive" : "active",
            membership == null ? null : membership.membershipId());
    }

    private static GroupProblem ownerCannotLeave() {
        return GroupProblem.conflict("transfer_ownership_first", "Transfer ownership before the current owner leaves.");
    }

    private static GroupProblem incompatibleTarget() {
        return GroupProblem.badRequest("invalid_invitation_target", "Provide only the email or international phone required by the channel.");
    }

    private static GroupProblem missingGroup() {
        return GroupProblem.notFound("group_not_found", "The group or membership could not be found.");
    }

    private static GroupProblem expiredInvite() {
        return new GroupProblem(HttpStatus.GONE, "invitation_expired", "This invitation is no longer valid.");
    }

    private static GroupProblem missingInvite() {
        return GroupProblem.notFound("invitation_not_found", "The invitation could not be found.");
    }

    private static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(token.getBytes(java.nio.charset.StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
