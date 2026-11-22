package com.example.waitlist;

public record CourseOffering(String offeringId, int capacity) {
    public CourseOffering {
        Ids.requireValid(offeringId);
        if (capacity <= 0) {
            throw new IllegalArgumentException("Capacity must be positive");
        }
    }
}
