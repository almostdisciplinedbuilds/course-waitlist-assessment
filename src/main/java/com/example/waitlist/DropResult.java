package com.example.waitlist;

import java.util.List;
import java.util.Objects;

public record DropResult(DropStatus status, List<String> promotedLearnerIds,
                         List<String> skippedIneligibleLearnerIds) {
    public DropResult {
        Objects.requireNonNull(status, "status");
        Ids.requireValidIds(promotedLearnerIds);
        Ids.requireValidIds(skippedIneligibleLearnerIds);
        promotedLearnerIds = List.copyOf(promotedLearnerIds);
        skippedIneligibleLearnerIds = List.copyOf(skippedIneligibleLearnerIds);
    }
}
