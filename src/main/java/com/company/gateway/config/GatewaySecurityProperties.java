package com.company.gateway.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

@ConfigurationProperties(prefix = "gateway.security")
public class GatewaySecurityProperties {

    private String keycloakJwkSetUri;
    private String keycloakExpectedIssuer;
    private List<String> keycloakAllowedClients = List.of("react-app-1");
    private String keycloakExpectedAudience = "";
    private String springAuthTokenPath = "/api/spend-insights/auth/token";
    private String springAuthRefreshPath = "/api/spend-insights/auth/refresh";
    private String springJwtMode = "HS256";
    private String springJwtSecret;
    private String springJwtJwksUri = "";
    private String sharedSecret;

    public String getKeycloakJwkSetUri() { return keycloakJwkSetUri; }
    public void setKeycloakJwkSetUri(String v) { this.keycloakJwkSetUri = v; }

    public String getKeycloakExpectedIssuer() { return keycloakExpectedIssuer; }
    public void setKeycloakExpectedIssuer(String v) { this.keycloakExpectedIssuer = v; }

    public List<String> getKeycloakAllowedClients() { return keycloakAllowedClients; }
    public void setKeycloakAllowedClients(List<String> v) { this.keycloakAllowedClients = v; }

    public String getKeycloakExpectedAudience() { return keycloakExpectedAudience; }
    public void setKeycloakExpectedAudience(String v) { this.keycloakExpectedAudience = v; }

    public String getSpringAuthTokenPath() { return springAuthTokenPath; }
    public void setSpringAuthTokenPath(String v) { this.springAuthTokenPath = v; }

    public String getSpringAuthRefreshPath() { return springAuthRefreshPath; }
    public void setSpringAuthRefreshPath(String v) { this.springAuthRefreshPath = v; }

    public String getSpringJwtMode() { return springJwtMode; }
    public void setSpringJwtMode(String v) { this.springJwtMode = v; }

    public String getSpringJwtSecret() { return springJwtSecret; }
    public void setSpringJwtSecret(String v) { this.springJwtSecret = v; }

    public String getSpringJwtJwksUri() { return springJwtJwksUri; }
    public void setSpringJwtJwksUri(String v) { this.springJwtJwksUri = v; }

    public String getSharedSecret() { return sharedSecret; }
    public void setSharedSecret(String v) { this.sharedSecret = v; }
}
