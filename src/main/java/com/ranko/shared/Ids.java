package com.ranko.shared;

import java.util.UUID;

/**
 * Single place where entity identifiers are minted.
 * <p>
 * IDs are assigned by the application, not by the database or by a Hibernate generator.
 * Two reasons this matters later:
 * <ul>
 *   <li>Bids need client-supplied IDs for idempotency (see DESIGN.md §5), so identity has
 *       to be expressible outside the persistence layer anyway.</li>
 *   <li>An entity has a stable ID from the moment it is constructed, which makes
 *       {@code equals}/{@code hashCode} on the ID safe — no "null ID before flush" trap.</li>
 * </ul>
 * Currently UUIDv4. Swapping to UUIDv7 (time-ordered, far better B-tree locality on a
 * high-insert table like {@code bids}) is a one-line change here and nowhere else.
 */
public final class Ids {

    private Ids() {
    }

    public static UUID newId() {
        return UUID.randomUUID();
    }
}
