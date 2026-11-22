# Course waitlist requirements

Status: revised requirements approved for implementation by the user on 2026-11-22.

## Objective and constraints

Build a bounded Java 17 service using Maven, JUnit 5, and an in-memory store. No starter project exists. Support one course offering in one JVM. The deliverable has no UI, catalog, payments, identity/authentication, multi-term registration, deployment, external or embedded database, or configurable policy engine.

## Functional requirements

| ID | Required behavior and acceptance evidence |
| --- | --- |
| FR-1 | Enroll a known, eligible learner when capacity remains; test available capacity and prerequisite rejection. |
| FR-2 | When full, enqueue an eligible learner once; test duplicates in both enrollment and waitlist states. |
| FR-3 | On an enrolled learner's drop, promote the earliest eligible waiting learner; test FIFO across multiple drops. |
| FR-4 | Reject ineligible new enrollment requests. Recheck prerequisites at promotion; skip and remove each now-ineligible waiting learner, continuing to the earliest eligible learner. Test revocation and multiple skipped entries. |
| FR-5 | Return clear typed outcomes for invalid requests, unknown learners, and repeated or non-member drops without corrupting state. Waitlisted drops return `DROPPED_WAITLISTED`, remove only that entry, preserve remaining FIFO order, and never promote. |
| FR-6 | Preserve capacity, uniqueness, enrollment/waitlist disjointness, work-conserving seats, and FIFO under concurrent operations through per-offering locking. Test concurrent enrollment, duplicates, drops, and profile changes. |
| FR-7 | Provide a controlled profile-update hook for prerequisite revocation; define its effect on existing enrollment and waitlist membership. |

## Design and submission requirements

Create root `DESIGN.md` before implementation. Specify service boundaries, domain/API contracts, outcomes, prerequisite policy, invariants, concurrency/persistence, assumptions, and trade-offs. Later deliverables include runnable code, focused tests, setup/test commands, limitations, and an AI-use record with prompts, dispositions, and verification evidence. Implementation and verification are now authorized by the user.

## Assumptions and decisions

One fixed prerequisite is represented by a boolean on an immutable learner profile. Learners are provisioned at service construction. Capacity is fixed and positive. Prerequisite changes govern future admission and promotion; they do not automatically evict an enrolled learner. A waitlisted learner who loses eligibility remains queued until promotion processing reaches them, when they are removed. No commercial, hosted-service, or revenue assumptions apply.

Course start-time and drop-deadline cutoffs are out of scope; drops are allowed at any lifecycle point. The user explicitly authorized implementation after these two review refinements.

## Follow-up constructor hardening (2026-11-22)

FR-8: Direct `DropResult` and `OfferingSnapshot` construction rejects null collections and malformed member IDs with `IllegalArgumentException`. Snapshots also validate offering ID and positive capacity. Preserve defensive copies. Recheck revoked/re-granted waitlisted retries and promotion outcomes. User explicitly authorized these focused fixes.
