package com.devops.dashboard.service;

/**
 * One Jenkins instance to read, whether it came from configuration at startup or
 * from a connection a user saved in the browser.
 *
 * @param baseUrl   Jenkins root URL
 * @param username  user the API token belongs to; null for anonymous access
 * @param token     API token, not the account password
 * @param jobs      comma separated job names; empty reads every visible job
 * @param maxBuilds how many builds to keep
 */
public record JenkinsTarget(String baseUrl, String username, String token, String jobs, int maxBuilds) {

    public boolean isConfigured() {
        return baseUrl != null && !baseUrl.trim().isEmpty();
    }

    /** Root URL without a trailing slash, safe to concatenate paths onto. */
    public String root() {
        if (!isConfigured()) {
            return "";
        }
        String url = baseUrl.trim();
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    public boolean hasCredentials() {
        return username != null && !username.trim().isEmpty()
                && token != null && !token.trim().isEmpty();
    }

    public int builds() {
        return maxBuilds > 0 ? maxBuilds : 20;
    }
}
