package com.devops.dashboard.service;

/**
 * One Docker Hub account and the repositories to list tags for.
 *
 * @param username     Docker Hub namespace the repositories live under
 * @param repositories comma separated repository names
 * @param token        personal access token; needed only for private repositories
 * @param maxTags      how many tags to read per repository
 */
public record RegistryTarget(String username, String repositories, String token, int maxTags) {

    public boolean isConfigured() {
        return username != null && !username.trim().isEmpty()
                && repositories != null && !repositories.trim().isEmpty();
    }

    public String owner() {
        return username == null ? "" : username.trim();
    }

    public int tags() {
        return maxTags > 0 ? maxTags : 15;
    }

    /** Label for the status chip, e.g. {@code sanjayhegde16/devops-dashboard}. */
    public String describe() {
        return owner() + "/" + (repositories == null ? "" : repositories.trim());
    }
}
