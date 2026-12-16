package com.circleup.groups;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
class GroupRepository {
    private final JdbcTemplate jdbc;

    GroupRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    record Group(UUID id, String name, UUID ownerId, String region, String organization, Instant createdAt) {}
    record Membership(UUID userId, UUID membershipId, boolean active, Instant joinedAt, Instant revokedAt) {}
    record Invitation(String tokenHash, UUID id, UUID groupId, UUID targetId,
                      String channel, UUID issuer, Instant issuedAt, Instant expiresAt, String state, UUID actor) {}

    private static final RowMapper<Group> GROUP = (rs, n) -> new Group(rs.getObject("id", UUID.class),
        rs.getString("group_name"), rs.getObject("owner_id", UUID.class), rs.getString("region"),
        rs.getString("organization"), rs.getObject("created_at", OffsetDateTime.class).toInstant());

    private static final RowMapper<Membership> MEMBER = (rs, n) -> new Membership(
        rs.getObject("user_id", UUID.class), rs.getObject("membership_id", UUID.class),
        rs.getBoolean("active"), rs.getObject("joined_at", OffsetDateTime.class).toInstant(),
        java.util.Optional.ofNullable(rs.getObject("revoked_at", OffsetDateTime.class)).map(OffsetDateTime::toInstant).orElse(null));

    private static final RowMapper<Invitation> INVITE = (rs, n) -> new Invitation(rs.getString("token_hash"),
        rs.getObject("id", UUID.class), rs.getObject("group_id", UUID.class),
        rs.getObject("target_user_id", UUID.class), rs.getString("channel"),
        rs.getObject("issued_by", UUID.class), rs.getObject("issued_at", OffsetDateTime.class).toInstant(),
        rs.getObject("expires_at", OffsetDateTime.class).toInstant(),
        rs.getString("state"), rs.getObject("acted_by", UUID.class));

    private static OffsetDateTime utc(Instant value) { return value.atOffset(ZoneOffset.UTC); }

    Optional<Group> group(UUID id, boolean lock) {
        return jdbc.query("SELECT * FROM circle_groups WHERE id=?" + (lock ? " FOR UPDATE" : ""), GROUP, id)
            .stream().findFirst();
    }

    List<Group> list(UUID caller, int size, long offset) {
        return jdbc.query("""
            SELECT g.* FROM circle_groups g JOIN group_memberships m ON m.group_id=g.id
            WHERE m.user_id=? AND m.active=TRUE ORDER BY g.created_at DESC, g.id LIMIT ? OFFSET ?
            """, GROUP, caller, size, offset);
    }

    void create(Group group, UUID membershipId) {
        jdbc.update("INSERT INTO circle_groups(id,group_name,owner_id,region,organization,created_at) VALUES(?,?,?,?,?,?)",
            group.id(), group.name(), group.ownerId(), group.region(), group.organization(), utc(group.createdAt()));
        activate(group.id(), group.ownerId(), membershipId, group.createdAt());
    }

    Optional<Membership> member(UUID groupId, UUID userId) {
        return jdbc.query("SELECT * FROM group_memberships WHERE group_id=? AND user_id=?", MEMBER, groupId, userId)
            .stream().findFirst();
    }

    List<Membership> activeMembers(UUID groupId) {
        return jdbc.query("""
            SELECT * FROM group_memberships WHERE group_id=? AND active=TRUE ORDER BY joined_at, user_id
            """, MEMBER, groupId);
    }

    long countActive(UUID groupId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM group_memberships WHERE group_id=? AND active=TRUE", Long.class, groupId);
    }

    // The caller holds the group-row write lock, so capacity and membership changes are serialized.
    void activate(UUID groupId, UUID userId, UUID membershipId, Instant at) {
        if (jdbc.update("""
            UPDATE group_memberships SET membership_id=?, active=TRUE, joined_at=? WHERE group_id=? AND user_id=?
            """, membershipId, utc(at), groupId, userId) == 0) {
            jdbc.update("""
                INSERT INTO group_memberships(group_id,user_id,membership_id,active,joined_at) VALUES(?,?,?,TRUE,?)
                """, groupId, userId, membershipId, utc(at));
        }
    }

    boolean deactivate(UUID groupId, UUID userId, Instant at) {
        return jdbc.update("UPDATE group_memberships SET active=FALSE, revoked_at=? WHERE group_id=? AND user_id=? AND active=TRUE",
            utc(at), groupId, userId) == 1;
    }

    void transfer(UUID groupId, UUID newOwner) {
        jdbc.update("UPDATE circle_groups SET owner_id=? WHERE id=?", newOwner, groupId);
    }

    Optional<Invitation> invitation(String tokenHash) {
        return jdbc.query("SELECT * FROM group_invitations WHERE token_hash=?", INVITE, tokenHash).stream().findFirst();
    }

    void invite(Invitation invite) {
        jdbc.update("""
            INSERT INTO group_invitations(token_hash,id,group_id,target_user_id,channel,issued_by,issued_at,expires_at,state)
            VALUES(?,?,?,?,?,?,?,?,?)
            """, invite.tokenHash(), invite.id(), invite.groupId(), invite.targetId(), invite.channel(),
            invite.issuer(), utc(invite.issuedAt()), utc(invite.expiresAt()), invite.state());
    }

    void revokePending(UUID groupId, Instant now) {
        jdbc.update("UPDATE group_invitations SET state='REVOKED', acted_at=? WHERE group_id=? AND state='PENDING'",
            utc(now), groupId);
    }

    void finish(Invitation invite, String state, UUID actor, Instant now) {
        int rows = jdbc.update("""
            UPDATE group_invitations SET state=?, acted_by=?, acted_at=? WHERE token_hash=? AND state='PENDING'
            """, state, actor, utc(now), invite.tokenHash());
        if (rows != 1) throw GroupProblem.conflict("invitation_already_used", "The invitation has already been used.");
    }
}
