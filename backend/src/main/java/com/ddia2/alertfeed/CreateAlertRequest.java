package com.ddia2.alertfeed;

public record CreateAlertRequest(
        long patientId,
        String alertType,
        String severity,
        String message
) {}
