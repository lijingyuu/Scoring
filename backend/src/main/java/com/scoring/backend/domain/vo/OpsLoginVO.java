package com.scoring.backend.domain.vo;

public class OpsLoginVO {

    private String token;
    /** ISO-8601，前端据此判断过期 */
    private String expiresAt;
    private String username;

    public String getToken() { return token; }
    public void setToken(String token) { this.token = token; }
    public String getExpiresAt() { return expiresAt; }
    public void setExpiresAt(String expiresAt) { this.expiresAt = expiresAt; }
    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }
}
