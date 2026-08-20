package com.devops.dashboard.controller;

import com.devops.dashboard.model.User;
import com.devops.dashboard.service.KubernetesService;
import com.devops.dashboard.service.UserService;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * Renders the dashboard shell. All panels are filled in by the browser from
 * /api/overview, so a refresh never needs a full page reload.
 */
@Controller
public class DashboardViewController {

    private final UserService userService;
    private final KubernetesService kubernetesService;

    public DashboardViewController(UserService userService, KubernetesService kubernetesService) {
        this.userService = userService;
        this.kubernetesService = kubernetesService;
    }

    @GetMapping("/")
    public String dashboard(Model model) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        String email = authentication == null ? "guest" : authentication.getName();
        User currentUser = userService.findByEmail(email);

        if (currentUser == null) {
            currentUser = new User(null, "Guest User", email, "", "ROLE_DEVELOPER");
        }

        model.addAttribute("currentUser", currentUser);
        model.addAttribute("defaultNamespace", kubernetesService.getDefaultNamespace());
        return "dashboard";
    }
}
