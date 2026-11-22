package com.example.waitlist;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;

/** Owns one offering's state. Every operation observes one complete locked transition. */
public final class CourseRegistrationService {
    private final CourseOffering offering;
    private final Map<String, LearnerProfile> profiles = new HashMap<>();
    private final Set<String> enrolled = new HashSet<>();
    private final LinkedHashSet<String> waitlist = new LinkedHashSet<>();
    private final ReentrantLock lock = new ReentrantLock();

    public CourseRegistrationService(CourseOffering offering, Collection<LearnerProfile> initialProfiles) {
        if (offering == null || initialProfiles == null) {
            throw new IllegalArgumentException("Offering and profiles are required");
        }
        this.offering = offering;
        for (LearnerProfile profile : initialProfiles) {
            if (profile == null || profiles.putIfAbsent(profile.learnerId(), profile) != null) {
                throw new IllegalArgumentException("Profiles must be nonnull and have unique IDs");
            }
        }
    }

    public EnrollmentResult enroll(String learnerId) {
        lock.lock();
        try {
            if (!Ids.valid(learnerId)) {
                return new EnrollmentResult(EnrollmentStatus.INVALID_REQUEST);
            }
            LearnerProfile profile = profiles.get(learnerId);
            if (profile == null) {
                return new EnrollmentResult(EnrollmentStatus.UNKNOWN_LEARNER);
            }
            if (enrolled.contains(learnerId)) {
                return new EnrollmentResult(EnrollmentStatus.ALREADY_ENROLLED);
            }
            if (waitlist.contains(learnerId)) {
                return new EnrollmentResult(EnrollmentStatus.ALREADY_WAITLISTED);
            }
            if (!profile.prerequisiteMet()) {
                return new EnrollmentResult(EnrollmentStatus.PREREQUISITE_NOT_MET);
            }
            if (enrolled.size() < offering.capacity()) {
                enrolled.add(learnerId);
                return new EnrollmentResult(EnrollmentStatus.ENROLLED);
            }
            waitlist.add(learnerId);
            return new EnrollmentResult(EnrollmentStatus.WAITLISTED);
        } finally {
            lock.unlock();
        }
    }

    public DropResult drop(String learnerId) {
        lock.lock();
        try {
            if (!Ids.valid(learnerId)) {
                return dropResult(DropStatus.INVALID_REQUEST);
            }
            if (!profiles.containsKey(learnerId)) {
                return dropResult(DropStatus.UNKNOWN_LEARNER);
            }
            if (!enrolled.remove(learnerId)) {
                // Removing a waiter never releases a seat or runs promotion.
                return dropResult(waitlist.remove(learnerId)
                        ? DropStatus.DROPPED_WAITLISTED : DropStatus.NOT_ENROLLED);
            }
            List<String> promoted = new ArrayList<>();
            List<String> skipped = new ArrayList<>();
            var iterator = waitlist.iterator();
            while (enrolled.size() < offering.capacity() && iterator.hasNext()) {
                String next = iterator.next();
                iterator.remove();
                if (profiles.get(next).prerequisiteMet()) {
                    enrolled.add(next);
                    promoted.add(next);
                } else {
                    skipped.add(next);
                }
            }
            return new DropResult(DropStatus.DROPPED, promoted, skipped);
        } finally {
            lock.unlock();
        }
    }

    // Controlled local/test hook: membership is never directly changed here.
    ProfileUpdateResult updatePrerequisite(String learnerId, boolean prerequisiteMet) {
        lock.lock();
        try {
            if (!Ids.valid(learnerId)) {
                return new ProfileUpdateResult(ProfileUpdateStatus.INVALID_REQUEST);
            }
            LearnerProfile profile = profiles.get(learnerId);
            if (profile == null) {
                return new ProfileUpdateResult(ProfileUpdateStatus.UNKNOWN_LEARNER);
            }
            if (profile.prerequisiteMet() == prerequisiteMet) {
                return new ProfileUpdateResult(ProfileUpdateStatus.UNCHANGED);
            }
            profiles.put(learnerId, new LearnerProfile(learnerId, prerequisiteMet));
            return new ProfileUpdateResult(ProfileUpdateStatus.UPDATED);
        } finally {
            lock.unlock();
        }
    }

    public OfferingSnapshot snapshot() {
        lock.lock();
        try {
            return new OfferingSnapshot(offering.offeringId(), offering.capacity(),
                    enrolled, new ArrayList<>(waitlist));
        } finally {
            lock.unlock();
        }
    }

    private static DropResult dropResult(DropStatus status) {
        return new DropResult(status, List.of(), List.of());
    }
}
