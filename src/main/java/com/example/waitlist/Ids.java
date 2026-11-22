package com.example.waitlist;

import java.util.Collection;

final class Ids {
    private Ids() { }

    static boolean valid(String id) {
        return id != null && !id.isBlank() && id.equals(id.strip());
    }

    static void requireValid(String id) {
        if (!valid(id)) {
            throw new IllegalArgumentException("ID must be nonblank and have no surrounding whitespace");
        }
    }

    static void requireValidIds(Collection<String> ids) {
        if (ids == null) {
            throw new IllegalArgumentException("ID collection must not be null");
        }
        ids.forEach(Ids::requireValid);
    }
}
