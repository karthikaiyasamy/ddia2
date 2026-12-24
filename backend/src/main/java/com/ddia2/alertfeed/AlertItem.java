package com.ddia2.alertfeed;

import java.time.OffsetDateTime;

/**
 * Read/write representation of a single clinical alert returned by feed and create endpoints.
 *
 * <p>Both the normalized source table ({@code alerts}) and the denormalized push table
 * ({@code clinician_feed}) project into this same record so pull, push, and hybrid responses
 * stay directly comparable in k6 load tests and the Angular UI.
 *
 * <p>Note for DDIA Ch. 5 (Encoding and Evolution): adding optional fields here affects both
 * JSON payloads and backward/forward compatibility with existing clients.
 *
 * @param id primary key from {@code alerts.id} (mapped from {@code clinician_feed.alert_id} on push reads)
 * @param patientId patient or broadcast unit that emitted the alert
 * @param alertType event category such as {@code FALL_DETECTED} or {@code CODE_BLUE}
 * @param severity urgency level ({@code LOW}, {@code MEDIUM}, {@code HIGH}, or {@code CRITICAL})
 * @param message human-readable clinical alert text
 * @param createdAt UTC-aware timestamp used for descending feed ordering
 */
public record AlertItem(
        long id,
        long patientId,
        String alertType,
        String severity,
        String message,
        OffsetDateTime createdAt
) {}
