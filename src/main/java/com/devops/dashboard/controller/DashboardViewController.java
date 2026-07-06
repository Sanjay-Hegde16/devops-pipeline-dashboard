package com.devops.dashboard.controller;

import com.devops.dashboard.model.User;
import com.devops.dashboard.service.DashboardService;
import com.devops.dashboard.service.UserService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class DashboardViewController {

    private final UserService userService;
    private final DashboardService dashboardService;

    @Autowired
    public DashboardViewController(UserService userService, DashboardService dashboardService) {
        this.userService = userService;
        this.dashboardService = dashboardService;
    }

    @GetMapping("/")
    public String dashboard(Model model) {
        String email = SecurityContextHolder.getContext().getAuthentication().getName();
        User currentUser = userService.findByEmail(email);

        if (currentUser == null) {
            // Fallback for security mock configurations
            currentUser = new User(null, "Guest User", email, "", "ROLE_DEVELOPER");
        }

        model.addAttribute("currentUser", currentUser);
        model.addAttribute("stats", dashboardService.getStats());
        model.addAttribute("pipelines", dashboardService.getBuildHistory());
        model.addAttribute("deployments", dashboardService.getDeployments());
        model.addAttribute("pods", dashboardService.getPods());
        model.addAttribute("images", dashboardService.getImages());
        model.addAttribute("alerts", dashboardService.getActiveAlerts());
        model.addAttribute("timeline", dashboardService.getTimelineEvents());

        return "dashboard";
    }
}
