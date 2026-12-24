package com.ddia2.alertfeed;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * REST surface for comparing DDIA Chapter 2 feed fan-out strategies side by side.
 *
 * <p>Exposes three modes against the same Postgres tables so {@code k6} and the Angular UI can
 * swap strategies without restarting the app:
 * <ul>
 *   <li><b>pull</b>: cheap writes, join at read time (good for broadcast units)</li>
 *   <li><b>push</b>: precomputed reads, fan-out inserts on write (collapses on broadcast units)</li>
 *   <li><b>hybrid</b>: push for normal patients, pull for {@code is_broadcast = true} units</li>
 * </ul>
 *
 * <p>Experiment results and JFR findings live in {@code notes/ch02.md}.
 */
@RestController
@RequestMapping("/api")
public class AlertController {

    private final AlertFeedRepository repository;

    public AlertController(AlertFeedRepository repository) {
        this.repository = repository;
    }

    /**
     * Returns basic liveness status and live row counts across all five tables.
     *
     * <p>Use this after load tests to observe write amplification directly (for example, watching
     * {@code clinician_feed} jump to nearly 5M rows after push broadcasts while {@code alerts}
     * stays much smaller).
     *
     * @return map containing {@code status} and per-table {@code counts}
     */
    @GetMapping("/health")
    public Map<String, Object> health() {
        return Map.of("status", "ok", "counts", repository.getCounts());
    }

    /**
     * Reads a clinician's feed using fan-out on read (pull mode).
     *
     * <p>{@code limit} is clamped to {@code [1, 200]} to protect against unbounded responses
     * skewing latency comparisons or exhausting memory on accidental large requests.
     *
     * @param clinicianId clinician whose assigned patients' alerts to fetch
     * @param limit maximum number of alerts to return (clamped to 1..200)
     * @return newest alerts across the clinician's assigned patients
     */
    @GetMapping("/clinicians/{clinicianId}/feed/pull")
    public List<AlertItem> getFeedPull(
            @PathVariable long clinicianId,
            @RequestParam(defaultValue = "50") int limit) {
        int safeLimit = Math.min(Math.max(limit, 1), 200);
        return repository.getFeedPull(clinicianId, safeLimit);
    }

    /**
     * Reads a clinician's precomputed feed using fan-out on write (push mode).
     *
     * @param clinicianId clinician whose materialized feed to read
     * @param limit maximum number of alerts to return (clamped to 1..200)
     * @return newest precomputed alerts from {@code clinician_feed}
     */
    @GetMapping("/clinicians/{clinicianId}/feed/push")
    public List<AlertItem> getFeedPush(
            @PathVariable long clinicianId,
            @RequestParam(defaultValue = "50") int limit) {
        int safeLimit = Math.min(Math.max(limit, 1), 200);
        return repository.getFeedPush(clinicianId, safeLimit);
    }

    /**
     * Reads a clinician's feed using hybrid fan-out (precomputed normal alerts merged with live
     * broadcast alerts).
     *
     * @param clinicianId clinician whose combined feed to read
     * @param limit maximum number of alerts to return (clamped to 1..200)
     * @return newest merged alerts across normal and broadcast patients
     */
    @GetMapping("/clinicians/{clinicianId}/feed/hybrid")
    public List<AlertItem> getFeedHybrid(
            @PathVariable long clinicianId,
            @RequestParam(defaultValue = "50") int limit) {
        int safeLimit = Math.min(Math.max(limit, 1), 200);
        return repository.getFeedHybrid(clinicianId, safeLimit);
    }

    /**
     * Creates an alert using the selected write strategy ({@code pull}, {@code push}, or
     * {@code hybrid}).
     *
     * <p>Note that {@code push} and {@code hybrid} execute fan-out synchronously inside the HTTP
     * request transaction, so write latency directly reflects Postgres work (see JFR profiling in
     * {@code notes/jfr-jmc-cheatsheet.md}). Moving this fan-out off the request path is a natural
     * follow-up for DDIA Ch. 12 (Stream Processing).
     *
     * @param mode write strategy: {@code pull}, {@code push}, or {@code hybrid}
     * @param request alert fields to persist
     * @return HTTP {@code 201 Created} with the stored {@link AlertItem}
     * @throws IllegalArgumentException if {@code mode} is not one of the three supported values
     */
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
