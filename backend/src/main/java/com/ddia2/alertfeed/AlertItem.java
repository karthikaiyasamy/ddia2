package com.ddia2.alertfeed;

import java.time.OffsetDateTime;

public record AlertItem(
        long id,
        long patientId,
        String alertType,
        String severity,
        String message,
        OffsetDateTime createdAt
) {}
