package com.ddia2.alertfeed;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class AlertController {

    private final AlertFeedRepository repository;

    public AlertController(AlertFeedRepository repository) {
        this.repository = repository;
    }

    @GetMapping("/health")
    public Map<String, Object> health() {
        return Map.of("status", "ok", "counts", repository.getCounts());
    }

    @GetMapping("/clinicians/{clinicianId}/feed/pull")
    public List<AlertItem> getFeedPull(
            @PathVariable long clinicianId,
            @RequestParam(defaultValue = "50") int limit) {
        int safeLimit = Math.min(Math.max(limit, 1), 200);
        return repository.getFeedPull(clinicianId, safeLimit);
    }

    @GetMapping("/clinicians/{clinicianId}/feed/push")
    public List<AlertItem> getFeedPush(
            @PathVariable long clinicianId,
            @RequestParam(defaultValue = "50") int limit) {
        int safeLimit = Math.min(Math.max(limit, 1), 200);
        return repository.getFeedPush(clinicianId, safeLimit);
    }

    @GetMapping("/clinicians/{clinicianId}/feed/hybrid")
    public List<AlertItem> getFeedHybrid(
            @PathVariable long clinicianId,
            @RequestParam(defaultValue = "50") int limit) {
        int safeLimit = Math.min(Math.max(limit, 1), 200);
        return repository.getFeedHybrid(clinicianId, safeLimit);
    }

    @PostMapping("/alerts")
    public ResponseEntity<AlertItem> createAlert(
            @RequestParam(defaultValue = "pull") String mode,
            @RequestBody CreateAlertRequest request) {
        AlertItem created = switch (mode.toLowerCase()) {
            case "pull" -> repository.createAlertPull(request);
            case "push" -> repository.createAlertPush(request);
            case "hybrid" -> repository.createAlertHybrid(request);
            default -> throw new IllegalArgumentException("mode must be 'pull', 'push', or 'hybrid'");
        };
        return ResponseEntity.status(201).body(created);
    }
}
