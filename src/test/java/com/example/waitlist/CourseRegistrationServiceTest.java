package com.example.waitlist;

import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import static com.example.waitlist.DropStatus.*;
import static com.example.waitlist.EnrollmentStatus.*;
import static org.junit.jupiter.api.Assertions.*;

@Timeout(20)
class CourseRegistrationServiceTest {
    private static CourseRegistrationService service(int capacity, String... ids) {
        return new CourseRegistrationService(new CourseOffering("course-1", capacity),
                Arrays.stream(ids).map(id -> new LearnerProfile(id, true)).toList());
    }

    private static CourseRegistrationService queued() {
        var service = service(1, "a", "b", "c", "d", "e");
        for (String id : List.of("a", "b", "c", "d", "e")) {
            service.enroll(id);
        }
        return service;
    }

    @Test
    void eligibleLearnersEnrollUntilCapacityThenWait() {
        var service = service(2, "a", "b", "c");
        assertEquals(ENROLLED, service.enroll("a").status());
        assertEquals(ENROLLED, service.enroll("b").status());
        assertEquals(WAITLISTED, service.enroll("c").status());
        assertEquals(new OfferingSnapshot("course-1", 2, Set.of("a", "b"), List.of("c")),
                service.snapshot());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void prerequisiteFailureLeavesStateUnchangedWhetherFullOrNot(boolean full) {
        var service = service(1, "a", "b");
        service.updatePrerequisite("b", false);
        if (full) service.enroll("a");
        var before = service.snapshot();
        assertEquals(PREREQUISITE_NOT_MET, service.enroll("b").status());
        assertEquals(before, service.snapshot());
    }

    @Test
    void duplicateRequestsPreserveMembershipAndPositionEvenAfterRevocation() {
        var service = queued();
        var before = service.snapshot();
        assertEquals(ALREADY_ENROLLED, service.enroll("a").status());
        assertEquals(ALREADY_WAITLISTED, service.enroll("c").status());
        service.updatePrerequisite("a", false);
        service.updatePrerequisite("c", false);
        assertEquals(ALREADY_ENROLLED, service.enroll("a").status());
        assertEquals(ALREADY_WAITLISTED, service.enroll("c").status());
        assertEquals(before, service.snapshot());
    }

    @Test
    void promotesInFifoOrderAcrossDropsAndRejoiningGoesToTail() {
        var service = queued();
        assertEquals(new DropResult(DROPPED, List.of("b"), List.of()), service.drop("a"));
        assertEquals(WAITLISTED, service.enroll("a").status());
        assertEquals(List.of("c", "d", "e", "a"), service.snapshot().waitlistedLearnerIds());
        for (var pair : List.of(List.of("b", "c"), List.of("c", "d"),
                List.of("d", "e"), List.of("e", "a"))) {
            assertEquals(new DropResult(DROPPED, List.of(pair.get(1)), List.of()),
                    service.drop(pair.get(0)));
        }
        assertEquals(Set.of("a"), service.snapshot().enrolledLearnerIds());
        assertTrue(service.snapshot().waitlistedLearnerIds().isEmpty());
    }

    @Test
    void skipsRevokedHeadAndMiddleWhenTheyReachFront() {
        var service = queued();
        service.updatePrerequisite("b", false);
        service.updatePrerequisite("d", false);
        assertEquals(new DropResult(DROPPED, List.of("c"), List.of("b")), service.drop("a"));
        assertEquals(List.of("d", "e"), service.snapshot().waitlistedLearnerIds());
        assertEquals(new DropResult(DROPPED, List.of("e"), List.of("d")), service.drop("c"));
        assertEquals(Set.of("e"), service.snapshot().enrolledLearnerIds());
        assertTrue(service.snapshot().waitlistedLearnerIds().isEmpty());
    }

    @Test
    void drainsEntirelyIneligibleQueueInOrderAndSeatCanBeReused() {
        var service = queued();
        List.of("b", "c", "d", "e").forEach(id -> service.updatePrerequisite(id, false));
        assertEquals(new DropResult(DROPPED, List.of(), List.of("b", "c", "d", "e")), service.drop("a"));
        assertEquals(new OfferingSnapshot("course-1", 1, Set.of(), List.of()), service.snapshot());
        assertEquals(PREREQUISITE_NOT_MET, service.enroll("b").status());
        service.updatePrerequisite("b", true);
        assertEquals(ENROLLED, service.enroll("b").status());
    }

    @Test
    void skipsConsecutiveIneligibleWaitersBeforeFirstEligible() {
        var service = queued();
        service.updatePrerequisite("b", false);
        service.updatePrerequisite("c", false);
        assertEquals(new DropResult(DROPPED, List.of("d"), List.of("b", "c")), service.drop("a"));
        assertEquals(List.of("e"), service.snapshot().waitlistedLearnerIds());
    }

    @Test
    void requalifyingBeforePromotionPreservesOriginalPosition() {
        var service = queued();
        var before = service.snapshot();
        service.updatePrerequisite("b", false);
        assertEquals(ALREADY_WAITLISTED, service.enroll("b").status());
        assertEquals(before, service.snapshot());
        service.updatePrerequisite("b", true);
        assertEquals(ALREADY_WAITLISTED, service.enroll("b").status());
        assertEquals(before, service.snapshot());
        assertEquals(new DropResult(DROPPED, List.of("b"), List.of()), service.drop("a"));
        assertEquals(List.of("c", "d", "e"), service.snapshot().waitlistedLearnerIds());
    }

    @Test
    void requalifyingAfterSkipRequiresExplicitRejoinAtTail() {
        var service = queued();
        service.updatePrerequisite("b", false);
        var before = service.snapshot();
        assertEquals(ALREADY_WAITLISTED, service.enroll("b").status());
        assertEquals(before, service.snapshot());
        assertEquals(new DropResult(DROPPED, List.of("c"), List.of("b")), service.drop("a"));
        assertEquals(PREREQUISITE_NOT_MET, service.enroll("b").status());
        service.updatePrerequisite("b", true);
        assertEquals(List.of("d", "e"), service.snapshot().waitlistedLearnerIds());
        assertEquals(WAITLISTED, service.enroll("b").status());
        assertEquals(List.of("d", "e", "b"), service.snapshot().waitlistedLearnerIds());
        assertEquals(List.of("d"), service.drop("c").promotedLearnerIds());
    }

    @ParameterizedTest
    @ValueSource(strings = {"b", "c", "e"})
    void droppingWaitlistedHeadMiddleOrTailOnlyRemovesSelectedEntry(String id) {
        var service = queued();
        // Even an ineligible head must remain untouched when another waiter drops.
        service.updatePrerequisite("b", false);
        service.updatePrerequisite(id, false);
        var before = service.snapshot();
        assertEquals(new DropResult(DROPPED_WAITLISTED, List.of(), List.of()), service.drop(id));
        var expected = new ArrayList<>(before.waitlistedLearnerIds());
        expected.remove(id);
        assertEquals(before.enrolledLearnerIds(), service.snapshot().enrolledLearnerIds());
        assertEquals(expected, service.snapshot().waitlistedLearnerIds());
        var after = service.snapshot();
        assertEquals(new DropResult(NOT_ENROLLED, List.of(), List.of()), service.drop(id));
        assertEquals(after, service.snapshot());
        service.updatePrerequisite(id, true);
        assertEquals(WAITLISTED, service.enroll(id).status());
        expected.add(id);
        assertEquals(expected, service.snapshot().waitlistedLearnerIds());
    }

    @Test
    void eligibleWaiterCanDropAndSurvivorsStillPromoteInOrder() {
        var service = queued();
        assertEquals(DROPPED_WAITLISTED, service.drop("c").status());
        assertEquals(List.of("b"), service.drop("a").promotedLearnerIds());
        assertEquals(List.of("d"), service.drop("b").promotedLearnerIds());
    }

    @Test
    void dropsWithoutWaitersAndRepeatedDropsHaveClearResults() {
        var service = service(1, "a", "b");
        var empty = service.snapshot();
        assertEquals(new DropResult(NOT_ENROLLED, List.of(), List.of()), service.drop("b"));
        assertEquals(empty, service.snapshot());
        service.enroll("a");
        assertEquals(new DropResult(DROPPED, List.of(), List.of()), service.drop("a"));
        assertEquals(new DropResult(NOT_ENROLLED, List.of(), List.of()), service.drop("a"));
        assertEquals(empty, service.snapshot());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t", " a", "a ", "\na", "a\n", "\u2003a", "a\u2003"})
    void invalidIdsReturnTypedResultsAndDoNotMutate(String id) {
        var service = queued();
        var before = service.snapshot();
        assertEquals(EnrollmentStatus.INVALID_REQUEST, service.enroll(id).status());
        assertEquals(new DropResult(DropStatus.INVALID_REQUEST, List.of(), List.of()), service.drop(id));
        assertEquals(ProfileUpdateStatus.INVALID_REQUEST, service.updatePrerequisite(id, false).status());
        assertEquals(before, service.snapshot());
    }

    @Test
    void unknownIdsAreDistinctFromMalformedOrNonMembers() {
        var service = queued();
        var before = service.snapshot();
        assertEquals(EnrollmentStatus.UNKNOWN_LEARNER, service.enroll("unknown").status());
        assertEquals(new DropResult(DropStatus.UNKNOWN_LEARNER, List.of(), List.of()), service.drop("unknown"));
        assertEquals(ProfileUpdateStatus.UNKNOWN_LEARNER,
                service.updatePrerequisite("unknown", true).status());
        assertEquals(before, service.snapshot());
    }

    @Test
    void profileUpdatesReportChangesWithoutEvictingEnrolledLearners() {
        var service = service(1, "a");
        service.enroll("a");
        var before = service.snapshot();
        assertEquals(ProfileUpdateStatus.UNCHANGED, service.updatePrerequisite("a", true).status());
        assertEquals(ProfileUpdateStatus.UPDATED, service.updatePrerequisite("a", false).status());
        assertEquals(ProfileUpdateStatus.UNCHANGED, service.updatePrerequisite("a", false).status());
        assertEquals(before, service.snapshot());
        service.drop("a");
        assertEquals(PREREQUISITE_NOT_MET, service.enroll("a").status());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", " bad", "bad ", "\t"})
    void malformedDomainIdsFailFast(String id) {
        assertThrows(IllegalArgumentException.class, () -> new CourseOffering(id, 1));
        assertThrows(IllegalArgumentException.class, () -> new LearnerProfile(id, true));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, Integer.MIN_VALUE})
    void nonPositiveCapacityIsRejected(int capacity) {
        assertThrows(IllegalArgumentException.class, () -> new CourseOffering("course", capacity));
    }

    @Test
    void malformedConstructionRejectedAndEmptyRegistryAllowed() {
        var offering = new CourseOffering("course", 1);
        var profile = new LearnerProfile("a", true);
        assertThrows(IllegalArgumentException.class, () -> new CourseRegistrationService(null, List.of()));
        assertThrows(IllegalArgumentException.class, () -> new CourseRegistrationService(offering, null));
        assertThrows(IllegalArgumentException.class,
                () -> new CourseRegistrationService(offering, Arrays.asList(profile, null)));
        assertThrows(IllegalArgumentException.class,
                () -> new CourseRegistrationService(offering, List.of(profile, new LearnerProfile("a", false))));
        var empty = new CourseRegistrationService(offering, List.of());
        assertEquals(EnrollmentStatus.UNKNOWN_LEARNER, empty.enroll("a").status());
        assertEquals(Set.of(), empty.snapshot().enrolledLearnerIds());
    }

    @Test
    void inputRegistryIsDefensivelyCopiedAndIdsAreCaseSensitive() {
        var profiles = new ArrayList<>(List.of(new LearnerProfile("a", true), new LearnerProfile("A", true)));
        var service = new CourseRegistrationService(new CourseOffering("course", 2), profiles);
        profiles.clear();
        assertEquals(ENROLLED, service.enroll("a").status());
        assertEquals(ENROLLED, service.enroll("A").status());
        assertEquals(Set.of("a", "A"), service.snapshot().enrolledLearnerIds());
    }

    @Test
    void snapshotsAndResultsAreImmutableAndDetachedFromFutureChanges() {
        var service = queued();
        var snapshot = service.snapshot();
        assertThrows(UnsupportedOperationException.class, () -> snapshot.enrolledLearnerIds().add("x"));
        assertThrows(UnsupportedOperationException.class, () -> snapshot.waitlistedLearnerIds().remove("b"));
        service.updatePrerequisite("b", false);
        var result = service.drop("a");
        assertThrows(UnsupportedOperationException.class, () -> result.promotedLearnerIds().add("x"));
        assertThrows(UnsupportedOperationException.class, () -> result.skippedIneligibleLearnerIds().clear());
        service.drop("c");
        assertEquals(Set.of("a"), snapshot.enrolledLearnerIds());
        assertEquals(List.of("b", "c", "d", "e"), snapshot.waitlistedLearnerIds());
        assertEquals(new DropResult(DROPPED, List.of("c"), List.of("b")), result);
        var enrolled = new HashSet<>(Set.of("a"));
        var waiting = new ArrayList<>(List.of("b"));
        var constructedSnapshot = new OfferingSnapshot("course", 1, enrolled, waiting);
        var constructedResult = new DropResult(DROPPED, waiting, waiting);
        enrolled.clear();
        waiting.clear();
        assertEquals(Set.of("a"), constructedSnapshot.enrolledLearnerIds());
        assertEquals(List.of("b"), constructedSnapshot.waitlistedLearnerIds());
        assertEquals(List.of("b"), constructedResult.promotedLearnerIds());
        assertEquals(List.of("b"), constructedResult.skippedIneligibleLearnerIds());
    }

    @Test
    void serviceInstancesOwnIndependentOfferingState() {
        var first = service(1, "a");
        var second = service(1, "a");
        first.enroll("a");
        first.updatePrerequisite("a", false);
        assertEquals(ENROLLED, second.enroll("a").status());
        first.drop("a");
        assertEquals(Set.of("a"), second.snapshot().enrolledLearnerIds());
    }

    @RepeatedTest(10)
    void concurrentAdmissionsNeverOversubscribeOrLoseLearners() throws Exception {
        String[] ids = IntStream.range(0, 24).mapToObj(i -> "learner-" + i).toArray(String[]::new);
        var service = service(5, ids);
        Callable<?>[] tasks = Arrays.stream(ids).map(id -> (Callable<?>) () -> {
            var result = service.enroll(id);
            assertInvariants(service.snapshot(), Set.of(ids));
            return result;
        }).toArray(Callable<?>[]::new);
        var results = together(tasks);
        assertEquals(5, results.stream().filter(r -> ((EnrollmentResult) r).status() == ENROLLED).count());
        assertEquals(19, results.stream().filter(r -> ((EnrollmentResult) r).status() == WAITLISTED).count());
        var snapshot = service.snapshot();
        assertInvariants(snapshot, Set.of(ids));
        var members = new HashSet<>(snapshot.enrolledLearnerIds());
        members.addAll(snapshot.waitlistedLearnerIds());
        assertEquals(Set.of(ids), members);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void concurrentSameLearnerRetriesCreateOneMembership(boolean full) throws Exception {
        var service = service(1, "a", "b");
        if (full) service.enroll("a");
        Callable<?>[] tasks = IntStream.range(0, 16)
                .mapToObj(i -> (Callable<?>) () -> service.enroll("b")).toArray(Callable<?>[]::new);
        var results = together(tasks);
        var initial = full ? WAITLISTED : ENROLLED;
        var duplicate = full ? ALREADY_WAITLISTED : ALREADY_ENROLLED;
        assertEquals(1, results.stream().filter(r -> ((EnrollmentResult) r).status() == initial).count());
        assertEquals(15, results.stream().filter(r -> ((EnrollmentResult) r).status() == duplicate).count());
        assertEquals(full ? List.of("b") : List.of(), service.snapshot().waitlistedLearnerIds());
        assertEquals(full ? Set.of("a") : Set.of("b"), service.snapshot().enrolledLearnerIds());
    }

    @RepeatedTest(20)
    void concurrentRepeatedEnrolledDropsReleaseOnlyOneSeat() throws Exception {
        var service = queued();
        var results = together(() -> service.drop("a"), () -> service.drop("a"));
        assertEquals(1, results.stream().filter(r -> ((DropResult) r).status() == DROPPED).count());
        assertEquals(1, results.stream().filter(r -> ((DropResult) r).status() == NOT_ENROLLED).count());
        assertEquals(Set.of("b"), service.snapshot().enrolledLearnerIds());
        assertEquals(List.of("c", "d", "e"), service.snapshot().waitlistedLearnerIds());
    }

    @RepeatedTest(20)
    void concurrentRepeatedWaitlistDropsDoNotReleaseSeats() throws Exception {
        var service = queued();
        var results = together(() -> service.drop("c"), () -> service.drop("c"));
        assertEquals(1, results.stream().filter(r -> ((DropResult) r).status() == DROPPED_WAITLISTED).count());
        assertEquals(1, results.stream().filter(r -> ((DropResult) r).status() == NOT_ENROLLED).count());
        assertEquals(Set.of("a"), service.snapshot().enrolledLearnerIds());
        assertEquals(List.of("b", "d", "e"), service.snapshot().waitlistedLearnerIds());
    }

    @RepeatedTest(30)
    void newcomerCannotStealSeatDuringDropAndSnapshotsStayCoherent() throws Exception {
        var service = service(1, "a", "b", "c");
        service.enroll("a");
        service.enroll("b");
        var results = together(() -> service.drop("a"), () -> service.enroll("c"), () -> {
            for (int i = 0; i < 50; i++) assertInvariants(service.snapshot(), Set.of("a", "b", "c"));
            return true;
        });
        assertEquals(new DropResult(DROPPED, List.of("b"), List.of()), results.get(0));
        assertEquals(new EnrollmentResult(WAITLISTED), results.get(1));
        assertEquals(Set.of("b"), service.snapshot().enrolledLearnerIds());
        assertEquals(List.of("c"), service.snapshot().waitlistedLearnerIds());
    }

    @Test
    void concurrentDistinctDropsPromoteExactlyTheEarliestWaiters() throws Exception {
        var service = service(2, "a", "b", "c", "d", "e");
        List.of("a", "b", "c", "d", "e").forEach(service::enroll);
        var results = together(() -> service.drop("a"), () -> service.drop("b"));
        var promoted = new HashSet<String>();
        for (Object result : results) {
            var drop = (DropResult) result;
            assertEquals(DROPPED, drop.status());
            assertEquals(1, drop.promotedLearnerIds().size());
            assertTrue(promoted.add(drop.promotedLearnerIds().get(0)));
        }
        assertEquals(Set.of("c", "d"), promoted);
        assertEquals(Set.of("c", "d"), service.snapshot().enrolledLearnerIds());
        assertEquals(List.of("e"), service.snapshot().waitlistedLearnerIds());
    }

    @RepeatedTest(30)
    void revocationRacingPromotionHasOnlyDocumentedSerialOutcomes() throws Exception {
        var service = service(1, "a", "b", "c");
        List.of("a", "b", "c").forEach(service::enroll);
        var results = together(() -> service.drop("a"), () -> service.updatePrerequisite("b", false));
        var drop = (DropResult) results.get(0);
        assertEquals(ProfileUpdateStatus.UPDATED, ((ProfileUpdateResult) results.get(1)).status());
        if (drop.promotedLearnerIds().equals(List.of("b"))) {
            assertEquals(new DropResult(DROPPED, List.of("b"), List.of()), drop);
            assertEquals(Set.of("b"), service.snapshot().enrolledLearnerIds());
            assertEquals(List.of("c"), service.snapshot().waitlistedLearnerIds());
        } else {
            assertEquals(new DropResult(DROPPED, List.of("c"), List.of("b")), drop);
            assertEquals(Set.of("c"), service.snapshot().enrolledLearnerIds());
            assertTrue(service.snapshot().waitlistedLearnerIds().isEmpty());
        }
        assertInvariants(service.snapshot(), Set.of("a", "b", "c"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void bothRevocationPromotionOrdersAreDeterministicallyVerified(boolean revokeFirst) throws Exception {
        var service = service(1, "a", "b", "c");
        List.of("a", "b", "c").forEach(service::enroll);
        var firstDone = new CountDownLatch(1);
        var results = together(() -> {
            if (!revokeFirst) assertTrue(firstDone.await(5, TimeUnit.SECONDS));
            try {
                return service.updatePrerequisite("b", false);
            } finally {
                if (revokeFirst) firstDone.countDown();
            }
        }, () -> {
            if (revokeFirst) assertTrue(firstDone.await(5, TimeUnit.SECONDS));
            try {
                return service.drop("a");
            } finally {
                if (!revokeFirst) firstDone.countDown();
            }
        });
        assertEquals(revokeFirst
                        ? new DropResult(DROPPED, List.of("c"), List.of("b"))
                        : new DropResult(DROPPED, List.of("b"), List.of()), results.get(1));
        assertEquals(Set.of(revokeFirst ? "c" : "b"), service.snapshot().enrolledLearnerIds());
    }

    @RepeatedTest(30)
    void waitlistDropRacingPromotionHasOnlyDocumentedSerialOutcomes() throws Exception {
        var service = service(1, "a", "b", "c");
        List.of("a", "b", "c").forEach(service::enroll);
        var results = together(() -> service.drop("a"), () -> service.drop("b"));
        var first = (DropResult) results.get(0);
        var second = (DropResult) results.get(1);
        if (second.status() == DROPPED_WAITLISTED) {
            assertEquals(new DropResult(DROPPED, List.of("c"), List.of()), first);
            assertEquals(new DropResult(DROPPED_WAITLISTED, List.of(), List.of()), second);
        } else {
            assertEquals(new DropResult(DROPPED, List.of("b"), List.of()), first);
            assertEquals(new DropResult(DROPPED, List.of("c"), List.of()), second);
        }
        assertEquals(Set.of("c"), service.snapshot().enrolledLearnerIds());
        assertTrue(service.snapshot().waitlistedLearnerIds().isEmpty());
    }

    private static void assertInvariants(OfferingSnapshot snapshot, Set<String> known) {
        assertTrue(snapshot.enrolledLearnerIds().size() <= snapshot.capacity());
        assertEquals(snapshot.waitlistedLearnerIds().size(), new HashSet<>(snapshot.waitlistedLearnerIds()).size());
        assertTrue(Collections.disjoint(snapshot.enrolledLearnerIds(), snapshot.waitlistedLearnerIds()));
        assertTrue(known.containsAll(snapshot.enrolledLearnerIds()));
        assertTrue(known.containsAll(snapshot.waitlistedLearnerIds()));
        if (snapshot.enrolledLearnerIds().size() < snapshot.capacity()) {
            assertTrue(snapshot.waitlistedLearnerIds().isEmpty());
        }
    }

    /** Starts all workers together, propagates their assertions, and always cleans up threads. */
    private static List<Object> together(Callable<?>... tasks) throws Exception {
        var executor = Executors.newFixedThreadPool(tasks.length);
        var ready = new CountDownLatch(tasks.length);
        var start = new CountDownLatch(1);
        List<Future<Object>> futures = new ArrayList<>();
        try {
            for (Callable<?> task : tasks) {
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    assertTrue(start.await(5, TimeUnit.SECONDS), "Worker start timed out");
                    return task.call();
                }));
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS), "Workers did not become ready");
            start.countDown();
            List<Object> results = new ArrayList<>();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            for (Future<Object> future : futures) {
                long remaining = deadline - System.nanoTime();
                assertTrue(remaining > 0, "Workers exceeded shared deadline");
                results.add(future.get(remaining, TimeUnit.NANOSECONDS));
            }
            return results;
        } finally {
            start.countDown();
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS), "Worker threads did not terminate");
        }
    }
}
