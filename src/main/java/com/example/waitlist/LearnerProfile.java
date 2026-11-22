package com.example.waitlist;

public record LearnerProfile(String learnerId, boolean prerequisiteMet) {
    public LearnerProfile {
        Ids.requireValid(learnerId);
    }
}
