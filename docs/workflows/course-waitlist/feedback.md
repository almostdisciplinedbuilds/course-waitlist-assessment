# Feedback

- F-1 / FR-5: direct waitlist drops with distinct status, no promotion, and stable survivor order. Resolved in `DESIGN.md` and `CourseRegistrationService.drop`; head/middle/tail, revoked-profile, repeat-drop and concurrency tests pass.
- F-2 / scope: explicitly exclude course start-time/drop-deadline cutoffs. Resolved in design/README; implementation has no lifecycle timing restriction.

Local implementation self-review found no actionable defects within scope. Verification evidence: `docs/verification/review.md`. No independent human implementation review is recorded.

- F-3 / FR-8: user-requested record-constructor guards and prerequisite-toggle retry checks resolved. DomainValidationTest: 21 executions; strengthened service suite: 185 executions. All 206 pass.
