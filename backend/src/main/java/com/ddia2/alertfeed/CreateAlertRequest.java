package com.ddia2.alertfeed;

/**
 * Inbound payload for {@code POST /api/alerts}.
 *
 * <p>Deliberately omits server-owned fields ({@code id}, {@code createdAt}) so Postgres generates
 * them inside {@code INSERT ... RETURNING}, keeping timestamps consistent across concurrent writers.
 *
 * @param patientId target patient id (for example, {@code 2001} for the broadcast unit in Experiment 3)
 * @param alertType event category such as {@code FALL_DETECTED} or {@code CODE_BLUE}
 * @param severity urgency level ({@code LOW}, {@code MEDIUM}, {@code HIGH}, or {@code CRITICAL})
 * @param message alert description shown in the clinician feed
 */
public record CreateAlertRequest(
        long patientId,
        String alertType,
        String severity,
        String message
) {}
