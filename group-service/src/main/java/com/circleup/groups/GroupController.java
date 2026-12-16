package com.circleup.groups;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class GroupController {
    private final GroupService service;
    private final Dependencies dependencies;

    GroupController(GroupService service, Dependencies dependencies) {
        this.service = service;
        this.dependencies = dependencies;
    }

    record CreateGroup(@NotBlank @Size(max = 100) String name) {}
    record InviteRequest(@Size(max = 8) String channel, @Size(max = 254) String email, @Size(max = 16) String phone) {}
    record TransferRequest(@NotNull UUID newOwnerId) {}

    @PostMapping("/api/v1/groups")
    ResponseEntity<GroupService.GroupView> create(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody CreateGroup data) {
        var result = service.create(subject(jwt), data.name());
        return ResponseEntity.created(URI.create("/api/v1/groups/" + result.groupId())).body(result);
    }

    @GetMapping("/api/v1/groups")
    List<GroupService.GroupView> list(@AuthenticationPrincipal Jwt jwt,
                                    @RequestParam(defaultValue = "0") @Min(0) int page,
                                    @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return service.list(subject(jwt), page, size);
    }

    @GetMapping("/api/v1/groups/{id}")
    GroupService.GroupDetail detail(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return service.detail(subject(jwt), id);
    }

    @PostMapping("/api/v1/groups/{id}/invitations")
    ResponseEntity<GroupService.InviteView> invite(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                                                  @Valid @RequestBody InviteRequest data) {
        return ResponseEntity.status(201).cacheControl(CacheControl.noStore())
            .body(service.invite(subject(jwt), id, data.channel(), data.email(), data.phone()));
    }

    @PostMapping("/api/v1/invitations/{token}/accept")
    ResponseEntity<GroupService.DecisionView> accept(@AuthenticationPrincipal Jwt jwt, @PathVariable String token) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.decide(subject(jwt), token, true));
    }

    @PostMapping("/api/v1/invitations/{token}/decline")
    ResponseEntity<GroupService.DecisionView> decline(@AuthenticationPrincipal Jwt jwt, @PathVariable String token) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.decide(subject(jwt), token, false));
    }

    @DeleteMapping("/api/v1/groups/{id}/members/{userId}")
    ResponseEntity<Void> remove(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @PathVariable UUID userId) {
        service.remove(subject(jwt), id, userId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/api/v1/groups/{id}/leave")
    ResponseEntity<Void> leave(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        service.leave(subject(jwt), id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/api/v1/groups/{id}/transfer-ownership")
    GroupService.GroupView transfer(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                                    @Valid @RequestBody TransferRequest data) {
        return service.transfer(subject(jwt), id, data.newOwnerId());
    }

    @GetMapping("/internal/groups/{id}/memberships/{userId}")
    GroupService.MembershipView membership(@RequestHeader(name = "X-Internal-Key", required = false) String key,
                                          @PathVariable UUID id, @PathVariable UUID userId) {
        dependencies.requireServiceKey(key);
        return service.membership(id, userId);
    }

    @GetMapping("/internal/groups/{id}/memberships")
    List<GroupService.MembershipView> memberships(@RequestHeader(name = "X-Internal-Key", required = false) String key,
                                                 @PathVariable UUID id) {
        dependencies.requireServiceKey(key);
        return service.memberships(id);
    }

    private GroupService.Actor subject(Jwt jwt) {
        if (jwt == null || jwt.getSubject() == null) throw GroupProblem.unauthorized();
        try {
            Object epoch = jwt.getClaims().get("securityEpoch");
            if (!(epoch instanceof String text)) throw GroupProblem.unauthorized();
            return new GroupService.Actor(UUID.fromString(jwt.getSubject()), UUID.fromString(text));
        } catch (IllegalArgumentException invalidSubject) {
            throw GroupProblem.unauthorized();
        }
    }
}
