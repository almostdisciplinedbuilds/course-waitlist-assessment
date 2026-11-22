package com.example.waitlist;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Collections;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static com.example.waitlist.DropStatus.DROPPED;

class DomainValidationTest {
    @Test
    void resultRejectsNullCollections() {
        assertThrows(IllegalArgumentException.class, () -> new DropResult(DROPPED, null, List.of()));
        assertThrows(IllegalArgumentException.class, () -> new DropResult(DROPPED, List.of(), null));
    }

    @Test
    void snapshotRejectsNullCollections() {
        assertThrows(IllegalArgumentException.class,
                () -> new OfferingSnapshot("course", 1, null, List.of()));
        assertThrows(IllegalArgumentException.class,
                () -> new OfferingSnapshot("course", 1, Set.of(), null));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", " a", "a ", "\ta", "a\n", "\u2003a"})
    void resultRejectsInvalidLearnerIdsInEitherList(String id) {
        // Singleton collections allow null so the record, rather than the fixture, rejects it.
        var invalid = Collections.singletonList(id);
        assertThrows(IllegalArgumentException.class, () -> new DropResult(DROPPED, invalid, List.of()));
        assertThrows(IllegalArgumentException.class, () -> new DropResult(DROPPED, List.of(), invalid));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", " a", "a ", "\ta", "a\n", "\u2003a"})
    void snapshotRejectsInvalidOfferingOrLearnerIds(String id) {
        assertThrows(IllegalArgumentException.class,
                () -> new OfferingSnapshot(id, 1, Set.of(), List.of()));
        assertThrows(IllegalArgumentException.class,
                () -> new OfferingSnapshot("course", 1, Collections.singleton(id), List.of()));
        assertThrows(IllegalArgumentException.class,
                () -> new OfferingSnapshot("course", 1, Set.of(), Collections.singletonList(id)));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, Integer.MIN_VALUE})
    void snapshotRejectsNonpositiveCapacity(int capacity) {
        assertThrows(IllegalArgumentException.class,
                () -> new OfferingSnapshot("course", capacity, Set.of(), List.of()));
    }
}
