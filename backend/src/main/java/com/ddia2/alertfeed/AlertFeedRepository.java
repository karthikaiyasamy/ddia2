package com.ddia2.alertfeed;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

@Repository
public class AlertFeedRepository {

    private final JdbcTemplate jdbc;

    private static final RowMapper<AlertItem> ALERT_ROW_MAPPER = (rs, rowNum) -> new AlertItem(
            rs.getLong("id"),
            rs.getLong("patient_id"),
            rs.getString("alert_type"),
            rs.getString("severity"),
            rs.getString("message"),
            rs.getObject("created_at", OffsetDateTime.class)
    );

    public AlertFeedRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Experiment 1: Fan-out on read (pull).
     * Joins care_assignments -> alerts at read time.
     */
    public List<AlertItem> getFeedPull(long clinicianId, int limit) {
        String sql = """
                SELECT a.id, a.patient_id, a.alert_type, a.severity, a.message, a.created_at
                FROM alerts a
                JOIN care_assignments ca ON ca.patient_id = a.patient_id
                WHERE ca.clinician_id = ?
                ORDER BY a.created_at DESC
                LIMIT ?
                """;
        return jdbc.query(sql, ALERT_ROW_MAPPER, clinicianId, limit);
    }

    /**
     * Experiment 2: Fan-out on write (push).
     * Reads precomputed rows straight from clinician_feed.
     */
    public List<AlertItem> getFeedPush(long clinicianId, int limit) {
        String sql = """
                SELECT alert_id AS id, patient_id, alert_type, severity, message, created_at
                FROM clinician_feed
                WHERE clinician_id = ?
                ORDER BY created_at DESC
                LIMIT ?
                """;
        return jdbc.query(sql, ALERT_ROW_MAPPER, clinicianId, limit);
    }

    /**
     * Experiment 4: Hybrid fan-out.
     * Merges precomputed normal alerts (clinician_feed) with live broadcast alerts (alerts where is_broadcast = true).
     * Uses CROSS JOIN LATERAL so Postgres applies ORDER BY created_at DESC LIMIT ? per broadcast unit
     * using idx_alerts_patient_created instead of scanning/sorting all broadcast alerts.
     */
    public List<AlertItem> getFeedHybrid(long clinicianId, int limit) {
        String sql = """
                (
                    SELECT alert_id AS id, patient_id, alert_type, severity, message, created_at
                    FROM clinician_feed
                    WHERE clinician_id = ?
                    ORDER BY created_at DESC
                    LIMIT ?
                )
                UNION
                (
                    SELECT b.id, b.patient_id, b.alert_type, b.severity, b.message, b.created_at
                    FROM care_assignments ca
                    JOIN patients p ON p.id = ca.patient_id
                    CROSS JOIN LATERAL (
                        SELECT a.id, a.patient_id, a.alert_type, a.severity, a.message, a.created_at
                        FROM alerts a
                        WHERE a.patient_id = p.id
                        ORDER BY a.created_at DESC
                        LIMIT ?
                    ) b
                    WHERE ca.clinician_id = ?
                      AND p.is_broadcast = TRUE
                    ORDER BY b.created_at DESC
                    LIMIT ?
                )
                ORDER BY created_at DESC
                LIMIT ?
                """;
        return jdbc.query(sql, ALERT_ROW_MAPPER, clinicianId, limit, limit, clinicianId, limit, limit);
    }

    /**
     * Insert an alert only (used for pull mode).
     */
    @Transactional
    public AlertItem createAlertPull(CreateAlertRequest req) {
        return insertAlert(req);
    }

    /**
     * Insert an alert AND fan out copies into clinician_feed for every assigned clinician.
     */
    @Transactional
    public AlertItem createAlertPush(CreateAlertRequest req) {
        AlertItem created = insertAlert(req);
        fanOutToClinicianFeed(created);
        return created;
    }

    /**
     * Experiment 4: Hybrid write.
     * Normal patients fan out to clinician_feed (fast reads).
     * Broadcast ("celebrity") patients write 1 row to alerts only (no write storm).
     */
    @Transactional
    public AlertItem createAlertHybrid(CreateAlertRequest req) {
        AlertItem created = insertAlert(req);
        Boolean isBroadcast = jdbc.queryForObject(
                "SELECT is_broadcast FROM patients WHERE id = ?",
                Boolean.class,
                created.patientId()
        );
        if (!Boolean.TRUE.equals(isBroadcast)) {
            fanOutToClinicianFeed(created);
        }
        return created;
    }

    private void fanOutToClinicianFeed(AlertItem created) {
        jdbc.update("""
                INSERT INTO clinician_feed (clinician_id, alert_id, patient_id, alert_type, severity, message, created_at)
                SELECT ca.clinician_id, ?, ?, ?, ?, ?, ?
                FROM care_assignments ca
                WHERE ca.patient_id = ?
                """,
                created.id(),
                created.patientId(),
                created.alertType(),
                created.severity(),
                created.message(),
                created.createdAt(),
                created.patientId()
        );
    }

    private AlertItem insertAlert(CreateAlertRequest req) {
        return jdbc.queryForObject("""
                INSERT INTO alerts (patient_id, alert_type, severity, message)
                VALUES (?, ?, ?, ?)
                RETURNING id, patient_id, alert_type, severity, message, created_at
                """,
                ALERT_ROW_MAPPER,
                req.patientId(),
                req.alertType(),
                req.severity(),
                req.message()
        );
    }

    public Map<String, Object> getCounts() {
        return Map.of(
                "clinicians", count("clinicians"),
                "patients", count("patients"),
                "care_assignments", count("care_assignments"),
                "alerts", count("alerts"),
                "clinician_feed", count("clinician_feed")
        );
    }

    private long count(String table) {
        Long value = jdbc.queryForObject("SELECT count(*) FROM " + table, Long.class);
        return value == null ? 0L : value;
    }
}
