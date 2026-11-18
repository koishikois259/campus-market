package cn.campusmarket.system.api;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class StatusController {
    private final String applicationName;

    public StatusController(@Value("${spring.application.name}") String applicationName) {
        this.applicationName = applicationName;
    }

    @GetMapping("/api/status")
    public StatusResponse status() {
        return new StatusResponse(applicationName, "UP");
    }

    public record StatusResponse(String application, String status) {}
}
