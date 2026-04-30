package chat.anonymous.app.controller;

import chat.anonymous.app.service.AdminService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/admin")
public class AdminController {

    private final AdminService adminService;

    public AdminController(AdminService adminService) {
        this.adminService = adminService;
    }

    @GetMapping("/sessions")
    public ResponseEntity<List<Map<String, Object>>> getActiveSessions() {
        return ResponseEntity.ok(adminService.getActiveSessions());
    }

    @GetMapping("/session/{id}")
    public ResponseEntity<Map<String, Object>> getSessionDetail(@PathVariable String id) {
        return ResponseEntity.ok(adminService.getSessionDetail(id));
    }

    @GetMapping("/metrics")
    public ResponseEntity<Map<String, Object>> getMetrics() {
        return ResponseEntity.ok(adminService.getMetrics());
    }

    @GetMapping("/events")
    public ResponseEntity<List<Map<String, Object>>> getEvents() {
        return ResponseEntity.ok(adminService.getRecentEvents());
    }

    @GetMapping("/user/{fingerprintHash}")
    public ResponseEntity<Map<String, Object>> getUserReputation(@PathVariable String fingerprintHash) {
        Map<String, Object> reputation = adminService.getUserReputation(fingerprintHash);
        if (reputation == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(reputation);
    }
}
