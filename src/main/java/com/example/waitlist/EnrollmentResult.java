package com.example.waitlist;

import java.util.Objects;

public record EnrollmentResult(EnrollmentStatus status) {
    public EnrollmentResult {
        Objects.requireNonNull(status, "status");
    }
}
