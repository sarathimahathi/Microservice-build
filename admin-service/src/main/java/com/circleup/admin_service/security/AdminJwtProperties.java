package com.circleup.admin_service.security;

import jakarta.validation.constraints.NotBlank;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Externalized JWT claim-mapping properties so the Admin Service does not
 * hardcode unconfirmed Identity Service claim names or role representations.
 */
@Validated
@ConfigurationProperties(prefix = "circleup.security.jwt")
public class AdminJwtProperties {

    @NotBlank(message = "circleup.security.jwt.user-id-claim must not be blank")
    private String userIdClaim = "sub";

    /**
     * Claim carrying role or authority values (for example "roles", "authorities", or "scope").
     * Left blank by default so unconfigured environments fail closed with zero privileged roles.
     */
    private String rolesClaim = "";

    private String rolePrefix = "ROLE_";

    private List<String> expectedAudience = new ArrayList<>();

    public String getUserIdClaim() {
        return userIdClaim;
    }

    public void setUserIdClaim(String userIdClaim) {
        this.userIdClaim = userIdClaim;
    }

    public String getRolesClaim() {
        return rolesClaim;
    }

    public void setRolesClaim(String rolesClaim) {
        this.rolesClaim = rolesClaim;
    }

    public String getRolePrefix() {
        return rolePrefix;
    }

    public void setRolePrefix(String rolePrefix) {
        this.rolePrefix = rolePrefix != null ? rolePrefix : "";
    }

    public List<String> getExpectedAudience() {
        return expectedAudience;
    }

    public void setExpectedAudience(List<String> expectedAudience) {
        this.expectedAudience = expectedAudience != null ? new ArrayList<>(expectedAudience) : new ArrayList<>();
    }
}
