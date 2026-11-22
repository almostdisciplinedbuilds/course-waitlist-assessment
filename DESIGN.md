# Course Enrollment and FIFO Waitlist Design

Status: design approved for implementation, including the user review refinements on 2026-11-22. Verification results are recorded separately from this specification.

## 1. Service Boundary & Scope

The service allocates a fixed number of seats for one course offering. It prevents duplicate participation and fills released seats from a FIFO waitlist while enforcing the prerequisite at admission and promotion.

In scope:

- A plain Java service with enrollment, dropping, and automatic waitlist promotion.
- A fixed learner registry, a controlled prerequisite-update hook, and immutable state snapshots for callers and tests.
- A single in-memory offering, atomic state transitions, and focused JUnit 5 tests built with Maven on Java 17.

Out of scope: frontend/UI, HTTP server, course catalog, payments, identity/authentication, multi-term registration, deployment, databases, distributed coordination, configurable policies, dynamic capacity changes, and course start-time/drop-deadline cutoffs. Drops are allowed at any point in the offering lifecycle. A caller or test invokes Java methods directly. The service is an assessment component in a trusted process, not a public endpoint.

Proposed components are `CourseRegistrationService`, immutable domain/result records, and `CourseRegistrationServiceTest` under standard Maven `src/main/java` and `src/test/java` directories. The service owns the store and lock; no repository abstraction or framework is needed for one in-memory offering.

## 2. Functional Requirements & Eligibility/Waitlist Policy

Eligibility means a known learner's current `prerequisiteMet` flag is `true`. This represents one fixed prerequisite; it is not inferred from names or supplied separately on each enrollment request.

### Enrollment

1. Validate the learner ID and look up the profile.
2. Return the existing membership outcome if already enrolled or waitlisted. A retry never adds a second record or changes queue position.
3. Reject an otherwise new request if the prerequisite is unmet, without creating membership.
4. If capacity remains, enroll the learner; otherwise append them to the waitlist.

Reject-at-enrollment applies to new admissions. An already-waitlisted learner whose prerequisite has since been revoked receives `ALREADY_WAITLISTED` on retry; this reports existing membership and grants no seat. An enrolled learner's retry similarly reports `ALREADY_ENROLLED`.

### Drop and promotion

An enrolled learner can be dropped with status `DROPPED`. Remove that enrollment and process the queue from its head in the same critical section:

1. Remove the head entry and recheck its current profile.
2. If ineligible, record its ID as skipped and permanently remove that queue membership. Continue scanning.
3. Enroll the first eligible learner, preserving FIFO among eligible entries.
4. Continue while a seat remains and the queue is nonempty. With fixed capacity and valid pre-state, one successful drop releases one seat and promotes at most one learner.

This is **skip-and-remove-at-promotion**. Revocation itself does not remove a waiting learner. If the learner becomes eligible again before their entry is processed, their original position still applies. Once skipped, becoming eligible does not restore the old entry; a new enrollment request joins at the tail if full.

If all waiting learners are ineligible, remove them and leave the seat vacant. A failed or repeated drop does not process the queue. Dropping a waitlisted learner returns `DROPPED_WAITLISTED` and removes only that entry, including when the learner is currently ineligible. It preserves FIFO order for everyone else, leaves enrolled seats unchanged, and does not process or promote any waiting learner. Known learners in neither membership state receive `NOT_ENROLLED`.

### Controlled profile updates

`updatePrerequisite` changes only an existing learner's prerequisite flag under the offering lock. It cannot replace IDs or change enrollment/queue collections. It allows deterministic revocation tests without exposing mutable profiles.

Revocation does not evict an already-enrolled learner: eligibility is an admission/promotion rule, not continuous enrollment validation. A revoked waiting learner can regain eligibility while retaining position until promotion processing removes them. Profile updates do not themselves trigger promotion because queued state only exists when all seats are occupied at completed operation boundaries.

## 3. Data & API Contract

All types below are the implementation contracts.

### Domain and owned state

| Type/state | Fields or representation | Rules |
| --- | --- | --- |
| `CourseOffering` | `String offeringId`, `int capacity` | Fixed after construction; nonblank ID and positive capacity. |
| `LearnerProfile` | `String learnerId`, `boolean prerequisiteMet` | Immutable record; updates replace the record. No personal data required. |
| Profiles | `Map<String, LearnerProfile>` | Defensive copy of initial profiles; fixed set of unique IDs. |
| Enrollments | `Set<String>` | One entry per enrolled learner; no caller-owned mutable references. |
| Waitlist | Insertion-ordered `LinkedHashSet<String>` | Unique membership, FIFO iteration, expected constant-time contains/append. |
| Lock | One private `ReentrantLock` | Protects every read and mutation of owned state. |

Learner and offering IDs are case-sensitive opaque strings. Null, blank, or surrounding-whitespace IDs are invalid; IDs are not silently trimmed. The initial registry rejects duplicate IDs and invalid/null profiles. Capacity zero or negative, null initial collections, and malformed construction data fail fast with `IllegalArgumentException` before a service becomes available. An empty registry is allowed.

### Operations and outcomes

Each service instance is bound to one offering; operation inputs do not accept an arbitrary offering ID.

| Operation | Input | Output contract |
| --- | --- | --- |
| Constructor | Offering and collection of initial profiles | Creates an empty enrollment set and waitlist with a defensively copied registry. |
| `enroll` | `String learnerId` | `EnrollmentResult(status)` with `ENROLLED`, `WAITLISTED`, `ALREADY_ENROLLED`, `ALREADY_WAITLISTED`, `PREREQUISITE_NOT_MET`, `UNKNOWN_LEARNER`, or `INVALID_REQUEST`. |
| `drop` | `String learnerId` | `DropResult(status, List<String> promotedLearnerIds, List<String> skippedIneligibleLearnerIds)` with `DROPPED`, `DROPPED_WAITLISTED`, `NOT_ENROLLED`, `UNKNOWN_LEARNER`, or `INVALID_REQUEST`. Lists report this operation's changes in queue order. |
| `updatePrerequisite` | `String learnerId`, `boolean prerequisiteMet` | `ProfileUpdateResult(status)` with `UPDATED`, `UNCHANGED`, `UNKNOWN_LEARNER`, or `INVALID_REQUEST`. |
| `snapshot` | None | `OfferingSnapshot(offeringId, capacity, Set<String> enrolledLearnerIds, List<String> waitlistedLearnerIds)`, an immutable, coherent copy. Waitlist order is authoritative; enrollment iteration order has no meaning. |

Validation precedence is malformed ID → unknown profile → membership-specific outcome → eligibility for a new enrollment. For `drop`, membership distinguishes enrolled, waitlisted, and neither; `NOT_ENROLLED` applies only to the last case. Results never use null lists; unsuccessful and `DROPPED_WAITLISTED` drops return empty lists. A successful drop can return empty promoted/skipped lists when nobody is waiting.

Expected caller/business failures use typed statuses, not exception messages or HTTP codes. Misconfigured construction uses exceptions. Unexpected programming/runtime errors are not converted into successful results. No persistence or external side effect can partially succeed; catastrophic JVM failures are outside the guarantee.

Snapshots and result collections are defensive, immutable copies. Direct `DropResult` and `OfferingSnapshot` construction rejects null collections and invalid contained IDs with `IllegalArgumentException`; snapshots also reject invalid offering IDs and nonpositive capacity. These data-carrier guards do not attempt to verify registry membership or reconstruct service transitions. The profile-update hook is package-private and used by same-package tests or a trusted local harness; it is not an authentication or authorization mechanism. There are no external writes, credentials, or remote AI calls at runtime.

## 4. System Invariants & Single-JVM Concurrency/Persistence Approach

For enrolled set `E`, ordered waitlist `W`, fixed capacity `C`, and known profile IDs `P`, every completed public operation and profile update preserves:

| Invariant | Meaning |
| --- | --- |
| Capacity | `0 <= size(E) <= C`, with fixed `C > 0`. |
| Uniqueness | Each learner occurs at most once in `E` and at most once in `W`. |
| Disjointness | No learner belongs to both `E` and `W`. |
| Referential integrity | Every member of `E` or `W` belongs to `P`. |
| Work-conserving seats | If `size(E) < C`, `W` is empty. Promotion drains ineligible entries and fills seats while possible. |
| Strict FIFO | Successful waitlist insertions define order. Promotion removes only from the head; eligible learners cannot be overtaken by later entries. Direct waitlist drops remove only the selected entry without reordering survivors. Retries and profile changes never reorder entries. |
| Eligibility at admission | Every transition into `E` checks the current prerequisite under the same lock as insertion. Existing enrollment may survive later revocation. |
| Safe rejected operations | Invalid/unknown requests, duplicates, prerequisite rejection, and non-enrolled drops leave state unchanged. |

### Locking and operation ordering

One lock per offering covers validation that depends on owned state, profile lookup/update, membership checks, seat allocation, enqueueing, dropping, the entire promotion loop, and snapshot copying. Release it in `finally`. Construction completes before publishing the instance. No collection or profile reference permits callers to bypass the lock.

The critical section is the transaction boundary and gives operations a single serial order. Concurrent requests are ordered by lock acquisition, not thread start time, wall-clock timestamps, or arrival outside the service. FIFO means successful insertion order under that lock; lock fairness is not a queue-order guarantee and is not required.

An enrollment racing with a drop observes either the complete pre-drop state or the complete post-promotion state. It cannot steal a seat released for an existing waiter. A revocation racing with promotion either occurs first and prevents admission, or occurs after admission and leaves that enrollment in place under the stated rule. Two drops of the same enrolled learner yield one `DROPPED` and one `NOT_ENROLLED`.

The store lives only as long as the service instance. Restart loses all profiles, enrollments, and queue state; there is no recovery journal, disk persistence, multi-process coordination, or distributed consistency claim.

### Planned verification

| Requirement | Focused JUnit 5 checks |
| --- | --- |
| FR-1 | Eligible enrollment below capacity; unmet prerequisite rejected with identical before/after snapshot. |
| FR-2 | Full offering enqueues; duplicate enrolled/waitlisted requests preserve counts and queue position. |
| FR-3 | Multiple waiting learners promote in insertion order across successive drops; newcomers cannot bypass waiters. |
| FR-4 | Revoke head and middle waiters; skip/remove them and promote the earliest eligible entry; drain an entirely ineligible queue; requalify before processing versus rejoin after removal. |
| FR-5 | Null/blank/whitespace-surrounded IDs, unknown IDs, and repeated drops return exact statuses and preserve state; malformed construction rejected. Drop waitlisted head/middle/tail entries, including revoked learners; verify unchanged enrolled seats, no promotion, survivor FIFO order, and repeat-drop behavior. |
| FR-6 | Start-gated concurrent enrollment beyond capacity, same-learner retries, repeated same-learner drops, and enrollment/drop races; assert final invariants and permitted outcomes. Exercise revocation/promotion races under both allowed serial outcomes and waitlist-drop/promotion races under their permitted serial outcomes. |
| FR-7 | Update returns `UPDATED`/`UNCHANGED`; invalid updates preserve state; revoking an enrolled learner does not evict; snapshots/results cannot be mutated. |

Concurrency tests use executors, latches/barriers, bounded waits, and propagated worker failures; no correctness checks depend on sleeps. Exact FIFO assertions use controlled sequential enqueueing before concurrent seat release, because thread scheduling alone cannot establish an expected enqueue order. Repeated race tests provide evidence, not a proof of all interleavings; the lock boundary also requires code review. All checks above are planned, with no passing-test claim at design time.

## 5. Key Assumptions & Architectural Trade-offs

| Decision | Rationale and cost |
| --- | --- |
| Insertion-ordered set for the queue | Encodes FIFO and uniqueness in one structure. A deque plus membership set also works but needs two structures kept consistent. Queue iteration/removal occurs only under the lock. |
| Per-offering lock | Makes multi-collection transitions atomic and easy to review. Serializes operations for this offering; long promotion scans hold the lock for longer. Separate concurrent collections alone would not make seat allocation atomic. |
| Skip and remove at promotion | Prevents an ineligible head from blocking available seats. Removed learners lose their old priority and must explicitly retry after becoming eligible. Retaining skipped entries would add a separate lifecycle and repeated scanning. |
| Typed business outcomes | Callers and tests can distinguish duplicates, invalid input, and prerequisite failure without parsing exceptions. Separate result/status types add a small amount of code. |
| In-memory store | Fits the bounded assessment with no setup, driver, schema, or transaction infrastructure. An embedded database would enable durability but adds machinery outside the requested scope. Memory is proportional to registered learners and memberships. |
| Fixed registry and prerequisite | Keeps the service focused on seat allocation. Profile provisioning and real prerequisite evaluation are not modeled; the hook simulates changing eligibility. |
| No automatic eviction | Makes prerequisite checks precise at admission/promotion. Continuous eligibility enforcement would require another explicitly designed workflow. |

Expected membership and profile lookups are constant time. A promotion may scan the entire waitlist; snapshots copy current membership. These are design estimates, not measured throughput or latency guarantees. There is no runtime provider/tool spend or hosted-service dependency; build dependencies are limited to the Java/Maven/JUnit toolchain. Unbounded learner provisioning, production access controls, durable recovery, and multi-JVM operation would require revisiting this design and remain outside the assessment.

### Future transport and load considerations

`EnrollmentResult` and `DropResult` express expected business outcomes explicitly: joining a waitlist, retrying an existing membership, or failing a prerequisite is normal service behavior. Typed statuses let callers handle each outcome without exception control flow or message parsing, and keep the service independent of a transport. Constructor validation and unexpected programming failures remain distinct; no custom exceptions or global exception handlers are needed for this slice.

A future REST adapter could map new `ENROLLED`/`WAITLISTED` memberships to HTTP `201`, duplicate membership outcomes and successful drops to `200`, malformed requests to `400`, unknown learners or absent memberships (`NOT_ENROLLED`) to `404`, and `PREREQUISITE_NOT_MET` to `409`. The response body would retain the typed status and promotion/skip details. These are proposed mappings; a REST contract would define resource URLs and retry semantics before implementation. A full course produces a successful waitlist membership, not an HTTP error.

Under heavy read load, `snapshot()` copying while holding the offering lock could delay mutations. Measure contention first; a future design could publish a versioned immutable snapshot for lock-free reads, trading additional write/copy cost for faster reads. Cached or paginated views would need an explicit freshness/version contract to avoid presenting mixed states. For multi-pod scaling, JVM-local locks would be insufficient: shared durable state and a transaction boundary serializing each offering's seat allocation, eligibility updates, queue ordering, and promotion would be required, with uniqueness constraints and an authoritative FIFO sequence. Independent offerings could be partitioned across owners, but one hot offering still needs coordinated writes. These options are outside the current implementation.
