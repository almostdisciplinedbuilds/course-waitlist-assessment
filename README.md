# Course waitlist

A Java 17 service for one course offering, with an in-memory learner registry, enrollment, FIFO waitlist promotion, and direct waitlist drops. No runtime dependencies, HTTP server, UI, database, or deployment are required. JUnit 5 is the sole declared dependency (test scope); its own platform dependencies and Maven build plugins are resolved normally.

## Setup and test

Install JDK 17 and Maven 3.8 or newer, then run from this directory:

```sh
java -version
mvn -version
mvn clean test
```

Maven must use JDK 17 or newer. The verified run used Maven 3.8.8 and JDK 17.0.12. If needed, select your installed JDK 17 explicitly (replace the placeholder path):

```sh
JAVA_HOME="/path/to/jdk-17" mvn clean test
```

If a user-level Maven mirror is unavailable, an empty temporary Maven settings file can restore public Maven Central for one invocation with `mvn -s /path/to/settings.xml clean test`. This was necessary to bootstrap one dependency on the assessment machine. Global Maven settings were not changed. Once dependencies were cached, the exact `mvn clean test` command passed with the original settings.

[Full console output](docs/verification/mvn-clean-test.log): **206 executions, 0 failures, 0 errors, 0 skipped**. Counts include parameterized cases and repeated concurrent scenarios, not 206 distinct test methods. Surefire regenerates detailed XML/text results in `target/surefire-reports/` on each run.

## Use the Java API

Compile with `mvn compile`, then invoke the public API from Java code or JShell (`jshell --class-path target/classes`):

```java
import com.example.waitlist.*;
import java.util.List;

var service = new CourseRegistrationService(
    new CourseOffering("course-1", 1),
    List.of(new LearnerProfile("a", true), new LearnerProfile("b", true)));
service.enroll("a"); // ENROLLED
service.enroll("b"); // WAITLISTED
service.drop("a");   // DROPPED; promotes b atomically
service.snapshot();  // immutable enrollment and FIFO waitlist snapshot
```

The service exposes `enroll`, `drop`, and `snapshot`; the prerequisite-update hook is package-private for controlled same-package tests or a local harness. Business failures return typed results; malformed constructor inputs throw `IllegalArgumentException`. IDs are case-sensitive and reject surrounding whitespace rather than silently trimming it.

## Policy and limits

- New ineligible admissions are rejected. Promotion rechecks eligibility and removes skipped ineligible waiters in FIFO order.
- Revocation does not evict an enrolled learner. A waiter requalified before processing keeps priority; after removal, they must rejoin explicitly at the tail when full.
- Direct waitlist drops return `DROPPED_WAITLISTED` with empty promotion/skip lists. They remove only the selected entry, even if ineligible, and never release a seat or process other waiters.
- Drops have no start-time or deadline restriction.
- State lasts for one service instance in one JVM. There is no persistence, authorization boundary, cross-process lock, or restart recovery.
- Each offering's lock serializes its operations. Queue scans hold that lock; no production throughput guarantee is claimed. Concurrent FIFO follows locked insertion order, not thread launch order.
- Tests use start gates, bounded waits, and worker failure propagation. Repeated races do not prove every possible interleaving. A local AI self-review is recorded; independent human implementation review is still a candidate responsibility.

See [DESIGN.md](DESIGN.md) for the contract, [AI_USE.md](AI_USE.md) for AI contribution and prompt records, and the [verification review](docs/verification/review.md) for acceptance mapping and evidence.

Published console logs retain test results; machine-specific paths are replaced with placeholders and trailing whitespace is normalized.
