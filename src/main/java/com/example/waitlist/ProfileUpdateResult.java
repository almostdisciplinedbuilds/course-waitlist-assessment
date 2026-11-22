package com.example.waitlist;

import java.util.Objects;

public record ProfileUpdateResult(ProfileUpdateStatus status) {
    public ProfileUpdateResult {
        Objects.requireNonNull(status, "status");
    }
}
