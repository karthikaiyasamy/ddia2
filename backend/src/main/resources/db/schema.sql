-- Clinical Alert Feed schema (DDIA2 Chapter 2)
-- Analogous to the social timeline:
--   clinicians       -> users reading the feed
--   patients         -> accounts/entities producing events
--   care_assignments -> follows (clinician subscribes to patient alerts)
--   alerts           -> posts / clinical events
--   clinician_feed   -> materialized home timeline (for fan-out on write)

CREATE TABLE IF NOT EXISTS clinicians (
    id         BIGSERIAL PRIMARY KEY,
    name       TEXT        NOT NULL,
    role       TEXT        NOT NULL,
    unit       TEXT        NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS patients (
    id           BIGSERIAL PRIMARY KEY,
    mrn          TEXT        NOT NULL UNIQUE,
    display_name TEXT        NOT NULL,
    unit         TEXT        NOT NULL,
    is_broadcast BOOLEAN     NOT NULL DEFAULT FALSE,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS care_assignments (
    clinician_id BIGINT      NOT NULL REFERENCES clinicians(id) ON DELETE CASCADE,
    patient_id   BIGINT      NOT NULL REFERENCES patients(id) ON DELETE CASCADE,
    assigned_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (clinician_id, patient_id)
);

CREATE TABLE IF NOT EXISTS alerts (
    id         BIGSERIAL PRIMARY KEY,
    patient_id BIGINT      NOT NULL REFERENCES patients(id) ON DELETE CASCADE,
    alert_type TEXT        NOT NULL,
    severity   TEXT        NOT NULL,
    message    TEXT        NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS clinician_feed (
    clinician_id BIGINT      NOT NULL REFERENCES clinicians(id) ON DELETE CASCADE,
    alert_id     BIGINT      NOT NULL REFERENCES alerts(id) ON DELETE CASCADE,
    patient_id   BIGINT      NOT NULL,
    alert_type   TEXT        NOT NULL,
    severity     TEXT        NOT NULL,
    message      TEXT        NOT NULL,
    created_at   TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (clinician_id, alert_id)
);

-- Baseline indexes (explicitly tracked so storage/index experiments are honest)
-- Lookup: "Which clinicians follow this patient?" (fan-out on write)
CREATE INDEX IF NOT EXISTS idx_assignments_patient
    ON care_assignments (patient_id, clinician_id);

-- Lookup: "Latest alerts for a set of patients" (fan-out on read)
CREATE INDEX IF NOT EXISTS idx_alerts_patient_created
    ON alerts (patient_id, created_at DESC);

-- Lookup: "Latest precomputed feed items for a clinician" (fan-out on write)
CREATE INDEX IF NOT EXISTS idx_feed_clinician_created
    ON clinician_feed (clinician_id, created_at DESC);
