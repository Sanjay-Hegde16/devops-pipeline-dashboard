package com.devops.dashboard.controller;

import com.devops.dashboard.service.DashboardService;
import com.devops.dashboard.service.PodLogStreamService;
import com.devops.dashboard.service.UserService;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Live pod logs, streamed to the browser as Server-Sent Events.
 *
 * <p>Separate from {@link DashboardApiController} because the response is a long
 * lived stream rather than a JSON document.</p>
 */
@RestController
@RequestMapping("/api/pods")
public class PodLogStreamController {

    private final DashboardService dashboardService;
    private final PodLogStreamService logStreamService;
    private final UserService userService;

    public PodLogStreamController(DashboardService dashboardService,
                                  PodLogStreamService logStreamService,
                                  UserService userService) {
        this.dashboardService = dashboardService;
        this.logStreamService = logStreamService;
        this.userService = userService;
    }

    @GetMapping(path = "/{name}/logs/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@PathVariable("name") String name,
                             @RequestParam(value = "namespace", required = false) String namespace,
                             @RequestParam(value = "container", required = false) String container,
                             @RequestParam(value = "tail", required = false, defaultValue = "200") int tail) {
        return logStreamService.stream(
                dashboardService.sourcesFor(userService.current()).cluster(),
                namespace, name, container, tail);
    }
}
