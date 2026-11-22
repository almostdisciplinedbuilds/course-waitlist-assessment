# AI prompt and use record

Tool: Codex in this local conversation, 2026-11-22. No external model calls are made by the resulting service. The user supplied the assessment, Java/Maven/JUnit scope, design direction, and review refinements. Codex authored the design, code, tests, and supporting documentation. The only recorded human review so far concerns the design; no independent human implementation review or independently authored tests are claimed.

## 1. Assessment intake

User prompt:

> Let's focus on building this assessment—take a look at the requirements and follow the step-by-step prompts I give you

Input: the assessment PDF. Response summary: identified the single-offering slice, scoped tests, explicit eligibility policy, and required AI-use evidence; waited for the next step. Disposition: retained as assessment context, not implementation authorization. Verification: extracted and visually inspected both PDF pages; the user subsequently supplied explicit project requirements.

## 2. Design prompt

The user supplied Java 17, Maven, JUnit 5, in-memory storage, six acceptance criteria, and scope boundaries. The actionable design prompt was:

```text
Task:
Create `DESIGN.md` at the repo root before writing any implementation code.
Cover:
1. Service Boundary & Scope (in-scope vs. out-of-scope).
2. Functional Requirements & Eligibility/Waitlist Policy (including reject-at-enrollment and skip-and-remove-at-promotion when a waitlisted learner is no longer eligible).
3. Data & API Contract (core domain entities, operation inputs/outputs, status outcomes, and controlled profile-update hook to test prerequisite revocation).
4. System Invariants & Single-JVM Concurrency/Persistence Approach (capacity, disjointness, uniqueness, work-conserving seats, strict FIFO order, and per-offering locking).
5. Key Assumptions & Architectural Trade-offs (queue structure, locking granularity, skip vs. retain on promotion, typed result outcomes vs. exceptions, and in-memory store vs. embedded database).
```

Response summary: proposed immutable records and snapshots, typed outcomes, an insertion-ordered set for waiting learners, and one lock spanning each operation and full promotion. Chose fixed boolean eligibility, a package-private profile-update hook, and no automatic eviction on revocation. Files informed: `DESIGN.md` and `docs/workflows/course-waitlist/requirements.md`.

Disposition: user reviewed the design and edited the drop policy in prompt 4 below. The initial suggestion that waitlisted drops return `NOT_ENROLLED` and that cancellation be excluded was superseded. The design was changed before code was written. Verification: consistency review of contracts/invariants and local document-link checks; implementation checks follow below.

## 3. Initial implementation request (interrupted)

```text
Implement the Java 17 Maven project and JUnit 5 test suite strictly following `DESIGN.md`.

Requirements:
1. Set up a standard Maven project targeting Java 17 with JUnit 5 as the only dependency.
2. Implement the service, domain models, and single-offering locking behavior specified in `DESIGN.md`.
3. Add focused JUnit 5 tests covering all planned verification checks in Section 4 of `DESIGN.md` (capacity limits, prerequisite failures, duplicate enrollment requests, FIFO promotion, skipping ineligible head/middle waiters, draining all-ineligible queues, requalifying before promotion vs. rejoining after skip, invalid/repeated drops, snapshot immutability, and concurrency).
4. Run `mvn clean test` and share the full console output along with any edge cases or subtle choices you made during implementation.
```

Response summary: inspected design/workflow artifacts and the installed toolchain. No application files were written before the user interrupted with the revised instruction below. Disposition: superseded by the refined contract, with Java/Maven/JUnit and verification requirements retained.

## 4. Human review refinements and final implementation prompt

```text
I reviewed the design and would like to update it with two refinements from my review:
1. Allow waitlisted learners to drop directly: since they do not hold an enrolled seat, dropping a waitlisted learner simply removes them from the waitlist (preserving FIFO order for everyone else) without affecting enrolled seats or triggering promotion, returning a distinct `DROPPED_WAITLISTED` status. Keep `NOT_ENROLLED` for learners who are neither enrolled nor waitlisted.
2. Note in the scope/assumptions that course start-time / drop-deadline cutoffs are intentionally out of scope for this bounded slice (drops are allowed at any point in the offering lifecycle).

Once the final design is updated, implement the complete Java 17 Maven project and JUnit 5 test suite strictly following the design we have made:
- Set up `pom.xml` for Java 17 and JUnit 5 with no extra dependencies.
- Implement the domain models, service, and single-offering locking behavior specified in design.
- Add focused JUnit 5 tests covering all planned verification checks in design, including dropping waitlisted learners (head, middle, and tail) without affecting enrolled seats, plus concurrency testss.
- Run `mvn clean test` and share the full console output.
```

Response summary: updated the design and requirements first, recorded explicit approval and artifact hashes, then implemented the service, records/statuses, Maven build, and JUnit tests. A waitlist-only drop returns before the promotion path. All shared reads/writes use one private offering lock; prerequisite updates and promotion cannot interleave within a transition. Runtime dependencies and additional infrastructure were not introduced.

Disposition: both human refinements accepted exactly. The original waitlist-drop behavior was rejected. Remaining design choices were implemented as documented. Files informed: `pom.xml`, all Java source/test files, revised design, and submission documentation.

## Verification and review evidence

- Codex reviewed validation precedence, defensive copying, queue removal/ordering, lock coverage and `finally` unlocks separately from writing the transitions. This is a local self-review, not an independent person or model review.
- Test expectations specify concrete status/membership outcomes from the design, rather than computing expected behavior using the service algorithm. Both revocation/promotion serial orders are exercised with explicit latch ordering; repeated races accept only documented outcomes.
- `mvn clean test` ran on Java 17.0.12: **185 executions, 0 failures, 0 errors, 0 skipped**. See [full output](docs/verification/mvn-clean-test.log) and [review/acceptance mapping](docs/verification/review.md).
- Surefire XML was inspected for actual counts and `java.version`; compiled production classes were checked for Java 17 major version 61. POM inspection confirmed one declared test dependency, JUnit Jupiter 5.11.4, and no runtime dependencies.
- The first attempt was blocked by sandbox Maven-cache permissions. An approved retry exposed an unavailable user-configured internal mirror. A temporary empty settings file bootstrapped missing artifacts from public Maven Central without changing global settings. The exact default-settings `mvn clean test` command then passed using cached dependencies.
- No runtime/deployment, external integration, load, or exhaustive concurrency verification is claimed. The candidate should personally inspect the code and rerun the documented command before submission.

## 5. Constructor and prerequisite-toggle follow-up

User prompt (actionable excerpt):

> In `DropResult` and `OfferingSnapshot`, what if someone passes `null` collections or invalid ID/capacity directly? Let's guard those constructors.
> Let's double-check tests for when a waitlisted learner has their prerequisite toggled (revoked then re-granted before a drop, calling `enroll` again while waitlisted, and getting skipped on a drop).

Disposition: accepted. Added shared collection/ID validation, snapshot offering/capacity guards, 21 constructor-validation test executions, and strengthened existing requalification/retry/skip tests. The existing service policy and locking remain unchanged. Local self-review and `mvn clean test` on JDK 17.0.12 verified **206 executions, zero failures/errors/skips**; see the canonical console log. Earlier 185-execution results describe the previous revision.
