package com.ddia2.alertfeed;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * Data-access layer implementing the three DDIA Chapter 2 feed fan-out strategies in plain SQL.
 *
 * <p>Core tradeoff:
 * <ul>
 *   <li><b>Pull (fan-out on read)</b>: O(1) write into {@code alerts}, heavier read-time join
 *       across the clinician's assigned patients.</li>
 *   <li><b>Push (fan-out on write)</b>: O(1) indexed read from {@code clinician_feed}, O(N) write
 *       amplification where N is the number of clinicians assigned to the patient.</li>
 *   <li><b>Hybrid</b>: push for normal patients, pull for broadcast ("celebrity") units flagged
 *       with {@code patients.is_broadcast = TRUE}.</li>
 * </ul>
 *
 * <p>Measured benchmarks, {@code EXPLAIN ANALYZE} plans, and JFR results live in
 * {@code notes/ch02.md}.
 */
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
     * Fan-out on read (pull mode).
     *
     * <p>Joins {@code care_assignments} and {@code alerts} on every request, so Postgres must
     * gather and sort alerts across all of the clinician's assigned patients (~25 in the baseline
     * seed) before applying {@code LIMIT}. In our baseline k6 run (95% reads), this capped
     * throughput at ~2,404 req/s (4.09 ms avg).
     *
     * @param clinicianId target clinician
     * @param limit maximum number of newest alerts to return
     * @return newest alerts sorted by {@code created_at DESC}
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
     * Fan-out on write (push mode).
     *
     * <p>Reads straight from {@code clinician_feed} using the composite index
     * {@code idx_feed_clinician_created (clinician_id, created_at DESC)}. Because {@code WHERE}
     * pins the leading column ({@code clinician_id}), Postgres walks only the newest {@code limit}
     * index entries even when the table holds ~5M rows.
     *
     * @param clinicianId target clinician
     * @param limit maximum number of newest alerts to return
     * @return newest precomputed alerts for this clinician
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
     * Hybrid read: merges precomputed normal alerts with live broadcast alerts.
     *
     * <p><b>Why {@code CROSS JOIN LATERAL} matters here:</b> our first version used a plain 3-table
     * join with an outer {@code ORDER BY a.created_at DESC LIMIT ?}. Postgres could not push the
     * limit down per patient (and had stale stats guessing 4 rows instead of 507,653), so it
     * scanned 557,721 rows per read (277.849 ms in {@code EXPLAIN ANALYZE}, 245.84 ms in k6).
     *
     * <p>{@code CROSS JOIN LATERAL} executes the {@code LIMIT} subquery per broadcast unit using
     * {@code idx_alerts_patient_created (patient_id, created_at DESC)}. That dropped the broadcast
     * branch to 50 rows scanned and 0.487 ms (570x faster) with zero new indexes.
     *
     * <p><b>Why {@code UNION} instead of {@code UNION ALL}:</b> deduplicates any pre-hybrid
     * broadcast rows that may still sit in {@code clinician_feed} from earlier push experiments.
     * On a freshly seeded database, {@code UNION ALL} would avoid that small dedupe step.
     *
     * @param clinicianId target clinician
     * @param limit maximum number of newest alerts to return
     * @return merged newest alerts from both normal and broadcast patients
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
     * Pull-mode write: inserts one row into {@code alerts} and stops.
     *
     * <p>Cost stays flat regardless of how many clinicians follow the patient (in Experiment 3's
     * broadcast storm, pull sustained ~12,005 req/s at 0.79 ms avg).
     *
     * @param req alert fields to insert
     * @return persisted alert with generated {@code id} and {@code createdAt}
     */
    @Transactional
    public AlertItem createAlertPull(CreateAlertRequest req) {
        return insertAlert(req);
    }

    /**
     * Push-mode write: inserts into {@code alerts} and synchronously fans out one copy per
     * assigned clinician into {@code clinician_feed} inside a single transaction.
     *
     * <p>Fast for small fan-out, but collapses on broadcast ("celebrity") units: in Experiment 3,
     * 1 broadcast alert triggered 500 feed inserts + 500 index updates (~619 req/s, 16.06 ms avg,
     * 510 ms max). JFR profiling confirmed 92% of socket read waits on port 5432 came from this
     * method.
     *
     * @param req alert fields to insert and fan out
     * @return persisted source alert
     */
    @Transactional
    public AlertItem createAlertPush(CreateAlertRequest req) {
        AlertItem created = insertAlert(req);
        fanOutToClinicianFeed(created);
        return created;
    }

    /**
     * Hybrid write: avoids broadcast write storms while keeping normal reads precomputed.
     *
     * <p>Always writes once to {@code alerts}, checks {@code patients.is_broadcast}, and skips
     * {@code clinician_feed} fan-out for broadcast units. Keeps the extra lookup lightweight (one
     * primary-key read) inside the same transaction so {@code alerts} and {@code clinician_feed}
     * cannot drift apart on partial failure.
     *
     * @param req alert fields to insert (and fan out only if the patient is not a broadcast unit)
     * @return persisted source alert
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

    /**
     * Copies a newly created alert into {@code clinician_feed} for every clinician assigned to
     * its patient using a single set-based {@code INSERT ... SELECT}.
     *
     * <p>Uses {@code idx_assignments_patient (patient_id, clinician_id)} to locate subscribers.
     */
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

    /**
     * Returns exact {@code SELECT count(*)} row totals for all five schema tables.
     *
     * <p>Convenient for small/medium lab datasets; note that in Postgres {@code count(*)} scans
     * visibility data rather than reading an O(1) counter, so it slows down as tables grow large.
     *
     * @return map of table name to exact row count
     */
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
