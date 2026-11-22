package com.example.waitlist;

import java.util.List;
import java.util.Set;

public record OfferingSnapshot(String offeringId, int capacity,
                               Set<String> enrolledLearnerIds, List<String> waitlistedLearnerIds) {
    public OfferingSnapshot {
        Ids.requireValid(offeringId);
        if (capacity <= 0) {
            throw new IllegalArgumentException("Capacity must be positive");
        }
        Ids.requireValidIds(enrolledLearnerIds);
        Ids.requireValidIds(waitlistedLearnerIds);
        enrolledLearnerIds = Set.copyOf(enrolledLearnerIds);
        waitlistedLearnerIds = List.copyOf(waitlistedLearnerIds);
    }
}
