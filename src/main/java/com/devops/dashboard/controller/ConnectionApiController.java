package com.devops.dashboard.controller;

import com.devops.dashboard.model.Integration;
import com.devops.dashboard.model.User;
import com.devops.dashboard.model.dto.IntegrationForm;
import com.devops.dashboard.model.dto.IntegrationView;
import com.devops.dashboard.service.IntegrationService;
import com.devops.dashboard.service.UserService;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Lets a developer connect their own cluster, Jenkins and registry from the
 * browser instead of restarting the application with new environment variables.
 *
 * <p>Nothing here takes a user id from the request: the owner is always the
 * signed-in account, and lookups are scoped to it.</p>
 */
@RestController
@RequestMapping("/api/connections")
public class ConnectionApiController {

    private final IntegrationService integrationService;
    private final UserService userService;

    public ConnectionApiController(IntegrationService integrationService, UserService userService) {
        this.integrationService = integrationService;
        this.userService = userService;
    }

    private User user() {
        User user = userService.current();
        if (user == null) {
            throw new IllegalArgumentException("Sign in again to manage connections.");
        }
        return user;
    }

    @GetMapping
    public ResponseEntity<List<IntegrationView>> list() {
        return ResponseEntity.ok(integrationService.listViews(user()));
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<IntegrationView> create(@RequestBody IntegrationForm form) {
        Integration saved = integrationService.save(user(), null, form);
        return ResponseEntity.ok(integrationService.view(saved));
    }

    @PutMapping(path = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<IntegrationView> update(@PathVariable("id") Long id,
                                                  @RequestBody IntegrationForm form) {
        Integration saved = integrationService.save(user(), id, form);
        return ResponseEntity.ok(integrationService.view(saved));
    }

    /**
     * Takes a kubeconfig as a file upload, so a developer can point the dashboard
     * at a cluster without opening the file and pasting it.
     */
    @PostMapping(path = "/kubeconfig", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<IntegrationView> uploadKubeconfig(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "id", required = false) Long id,
            @RequestParam(value = "name", required = false) String name,
            @RequestParam(value = "contextName", required = false) String contextName,
            @RequestParam(value = "namespace", required = false) String namespace,
            @RequestParam(value = "insecureSkipTlsVerify", required = false,
                    defaultValue = "false") boolean insecure) throws IOException {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("Choose a kubeconfig file to upload.");
        }
        IntegrationForm form = new IntegrationForm();
        form.setType(Integration.Type.KUBERNETES.name());
        form.setAuthMode(Integration.AuthMode.KUBECONFIG.name());
        form.setName(name == null || name.trim().isEmpty() ? file.getOriginalFilename() : name);
        form.setContextName(contextName);
        form.setNamespace(namespace);
        form.setInsecureSkipTlsVerify(insecure);
        form.setActive(true);
        form.setSecret(new String(file.getBytes(), StandardCharsets.UTF_8));

        Integration saved = integrationService.save(user(), id, form);
        return ResponseEntity.ok(integrationService.view(saved));
    }

    /** Context names inside an uploaded kubeconfig, so the user can pick one. */
    @GetMapping("/{id}/contexts")
    public ResponseEntity<List<String>> contexts(@PathVariable("id") Long id) {
        return ResponseEntity.ok(integrationService.contextNames(user(), id));
    }

    /** Checks the connection against the real system and reports what happened. */
    @PostMapping("/{id}/test")
    public ResponseEntity<Map<String, Object>> test(@PathVariable("id") Long id) {
        String failure = integrationService.test(user(), id);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("success", failure == null);
        response.put("message", failure == null ? "Connected." : failure);
        return ResponseEntity.ok(response);
    }

    /** Makes this the connection of its type that the dashboard reads. */
    @PostMapping("/{id}/activate")
    public ResponseEntity<IntegrationView> activate(@PathVariable("id") Long id) {
        return ResponseEntity.ok(integrationService.view(integrationService.activate(user(), id)));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Map<String, Object>> delete(@PathVariable("id") Long id) {
        integrationService.delete(user(), id);
        Map<String, Object> response = new HashMap<>();
        response.put("success", true);
        return ResponseEntity.ok(response);
    }

    /** Bad input is the normal case here, so it answers with a readable message. */
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, Object>> onBadRequest(IllegalArgumentException e) {
        return problem(HttpStatus.BAD_REQUEST, e.getMessage());
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<Map<String, Object>> onFileTooLarge(MaxUploadSizeExceededException e) {
        return problem(HttpStatus.PAYLOAD_TOO_LARGE,
                "That file is larger than this server accepts. A kubeconfig is a few kilobytes.");
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<Map<String, Object>> onStorageRefusal(DataIntegrityViolationException e) {
        return problem(HttpStatus.BAD_REQUEST,
                "Those values could not be stored. Check the lengths of the names and URLs.");
    }

    /**
     * Everything else, so a failure still reads as a sentence in the UI instead of
     * a stack trace: an unreadable upload, or encryption failing outright.
     */
    @ExceptionHandler({IOException.class, IllegalStateException.class})
    public ResponseEntity<Map<String, Object>> onUnexpected(Exception e) {
        return problem(HttpStatus.INTERNAL_SERVER_ERROR,
                "The connection could not be saved: " + (e.getMessage() == null ? "unknown error" : e.getMessage()));
    }

    private ResponseEntity<Map<String, Object>> problem(HttpStatus status, String message) {
        Map<String, Object> response = new HashMap<>();
        response.put("success", false);
        response.put("error", message);
        return ResponseEntity.status(status).body(response);
    }
}
