package com.ddia2.alertfeed;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * Deterministic dataset generator for repeatable DDIA Chapter 2 load tests.
 *
 * <p>Runs only when {@code --seed} is passed on startup (for example,
 * {@code mvn spring-boot:run -Dspring-boot.run.arguments="--seed"}). Uses a fixed PRNG seed
 * ({@value #RANDOM_SEED}) so pull, push, and hybrid comparisons run against identical graph
 * topology and alert distributions.
 *
 * <p>At the end of seeding, executes {@code ANALYZE} so Postgres query planner statistics match
 * the freshly loaded tables. As seen in Experiment 4, skipping {@code ANALYZE} after bulk inserts
 * can cause massive row-count misestimates (4 estimated vs 507,653 actual).
 */
@Component
public class SeedRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SeedRunner.class);
    private static final long RANDOM_SEED = 42L;

    private final JdbcTemplate jdbc;
    private final int numClinicians;
    private final int numPatients;
    private final int assignmentsPerClinician;
    private final int numAlerts;

    /**
     * Builds the seed runner with configurable dataset sizes from {@code application.yml}.
     *
     * @param jdbc Spring {@link JdbcTemplate} connected to the target Postgres database
     * @param numClinicians number of clinician rows to generate ({@code app.seed.clinicians})
     * @param numPatients number of normal patient rows to generate ({@code app.seed.patients})
     * @param assignmentsPerClinician patients assigned to each clinician ({@code app.seed.assignments-per-clinician})
     * @param numAlerts historical alert rows spread across the last 30 days ({@code app.seed.alerts})
     */
    public SeedRunner(
            JdbcTemplate jdbc,
            @Value("${app.seed.clinicians:500}") int numClinicians,
            @Value("${app.seed.patients:2000}") int numPatients,
            @Value("${app.seed.assignments-per-clinician:25}") int assignmentsPerClinician,
            @Value("${app.seed.alerts:50000}") int numAlerts) {
        this.jdbc = jdbc;
        this.numClinicians = numClinicians;
        this.numPatients = numPatients;
        this.assignmentsPerClinician = assignmentsPerClinician;
        this.numAlerts = numAlerts;
    }

    /**
     * Truncates all five tables, reloads deterministic synthetic data in batches, backfills
     * {@code clinician_feed}, and refreshes planner statistics with {@code ANALYZE}.
     *
     * <p>No-op unless {@code --seed} is present in {@code args}, keeping normal restarts safe.
     * Alerts are flushed in batches of 1,000 rows to balance JDBC round-trips against heap usage.
     *
     * @param args Spring Boot application arguments checked for {@code --seed}
     */
    @Override
    public void run(ApplicationArguments args) {
        if (!args.containsOption("seed")) {
            return;
        }

        long startMs = System.currentTimeMillis();
        Random rng = new Random(RANDOM_SEED);

        log.info("Resetting tables...");
        jdbc.execute("TRUNCATE clinician_feed, alerts, care_assignments, patients, clinicians RESTART IDENTITY CASCADE");

        String[] roles = {"RN", "MD", "NP", "RT", "CareAide"};
        String[] units = {"MedSurg-A", "MedSurg-B", "Oncology", "Geriatrics", "Cardiology"};
        String[] alertTypes = {"FALL_DETECTED", "HR_HIGH", "SPO2_LOW", "BP_HIGH", "MED_DUE"};
        String[] severities = {"LOW", "MEDIUM", "HIGH", "CRITICAL"};

        log.info("Seeding {} clinicians...", numClinicians);
        List<Object[]> clinicianRows = new ArrayList<>(numClinicians);
        for (int i = 1; i <= numClinicians; i++) {
            clinicianRows.add(new Object[]{
                    "Clinician " + i,
                    roles[rng.nextInt(roles.length)],
                    units[rng.nextInt(units.length)]
            });
        }
        jdbc.batchUpdate("INSERT INTO clinicians (name, role, unit) VALUES (?, ?, ?)", clinicianRows);

        log.info("Seeding {} patients...", numPatients);
        List<Object[]> patientRows = new ArrayList<>(numPatients);
        for (int i = 1; i <= numPatients; i++) {
            patientRows.add(new Object[]{
                    String.format("MRN-%06d", i),
                    "Patient " + i,
                    units[rng.nextInt(units.length)],
                    false
            });
        }
        jdbc.batchUpdate(
                "INSERT INTO patients (mrn, display_name, unit, is_broadcast) VALUES (?, ?, ?, ?)",
                patientRows
        );

        log.info("Seeding care assignments ({} per clinician)...", assignmentsPerClinician);
        List<Object[]> assignmentRows = new ArrayList<>(numClinicians * assignmentsPerClinician);
        for (int c = 1; c <= numClinicians; c++) {
            Set<Integer> chosen = new LinkedHashSet<>();
            while (chosen.size() < Math.min(assignmentsPerClinician, numPatients)) {
                chosen.add(1 + rng.nextInt(numPatients));
            }
            for (int p : chosen) {
                assignmentRows.add(new Object[]{(long) c, (long) p});
            }
        }
        jdbc.batchUpdate(
                "INSERT INTO care_assignments (clinician_id, patient_id) VALUES (?, ?)",
                assignmentRows
        );

        log.info("Seeding {} alerts over the last 30 days...", numAlerts);
        Instant now = Instant.now();
        long thirtyDaysSeconds = ChronoUnit.DAYS.getDuration().getSeconds() * 30;
        List<Object[]> alertRows = new ArrayList<>(1000);
        for (int i = 1; i <= numAlerts; i++) {
            long patientId = 1 + rng.nextInt(numPatients);
            String alertType = alertTypes[rng.nextInt(alertTypes.length)];
            String severity = severities[rng.nextInt(severities.length)];
            Instant createdAt = now.minusSeconds((long) (rng.nextDouble() * thirtyDaysSeconds));
            alertRows.add(new Object[]{
                    patientId,
                    alertType,
                    severity,
                    alertType + " event #" + i + " for patient " + patientId,
                    Timestamp.from(createdAt)
            });
            if (alertRows.size() == 1000 || i == numAlerts) {
                jdbc.batchUpdate(
                        "INSERT INTO alerts (patient_id, alert_type, severity, message, created_at) VALUES (?, ?, ?, ?, ?)",
                        alertRows
                );
                alertRows.clear();
            }
        }

        log.info("Backfilling clinician_feed from alerts + care_assignments...");
        int feedRows = jdbc.update("""
                INSERT INTO clinician_feed (clinician_id, alert_id, patient_id, alert_type, severity, message, created_at)
                SELECT ca.clinician_id, a.id, a.patient_id, a.alert_type, a.severity, a.message, a.created_at
                FROM alerts a
                JOIN care_assignments ca ON ca.patient_id = a.patient_id
                """);

        jdbc.execute("ANALYZE");
        long elapsedMs = System.currentTimeMillis() - startMs;
        log.info("Seed complete in {} ms (clinician_feed rows: {}).", elapsedMs, feedRows);
    }
}
