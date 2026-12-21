package dev.circle;

import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.info.Info;
import io.swagger.v3.oas.annotations.security.*;
import io.swagger.v3.oas.annotations.servers.Server;
import org.springframework.context.annotation.Configuration;

@Configuration
@OpenAPIDefinition(
    info = @Info(title = "CircleUp · Location", version = "1.0",
        description = "Authorize with Keycloak. Use a group UUID from GET /api/groups. PUT requires lat, lng and until (Unix milliseconds within the next eight hours). DELETE stops your share."),
    servers = @Server(url = "/"),
    security = @SecurityRequirement(name = "Keycloak", scopes = "openid"))
@SecurityScheme(name = "Keycloak", type = SecuritySchemeType.OAUTH2,
    flows = @OAuthFlows(authorizationCode = @OAuthFlow(
        authorizationUrl = ApiDocs.OIDC + "/auth",
        tokenUrl = ApiDocs.OIDC + "/token",
        scopes = @OAuthScope(name = "openid", description = "Sign in to CircleUp"))))
class ApiDocs {
    static final String OIDC = "http://localhost:8180/realms/circle/protocol/openid-connect";
}
