# Ranko

Sealed-bid second-price (Vickrey) auctions for one-of-one physical artworks.

Architecture and rationale: **[DESIGN.md](DESIGN.md)**.

---

## Status

**Phase 0 complete** — skeleton stands up, Flyway → Postgres → Hibernate pipeline proven by tests.
Next: Phase 1, the bid write path.

## Requirements

- JDK 21+
- Docker (for the local database, and for Testcontainers during tests)

## Running

```bash
# 1. Start Postgres
docker compose up -d

# 2. Run the app
./gradlew bootRun

# 3. Verify
curl localhost:8080/actuator/health
# {"status":"UP","components":{"db":{"status":"UP",...}}}
```

Stop the database with `docker compose down`, or `docker compose down -v` to also wipe the
volume and start from an empty schema.

## Testing

```bash
./gradlew test
```

Tests do **not** use the Compose database — Testcontainers starts a throwaway Postgres per
test run, so the suite is self-contained and safe to run against a dirty local DB. Docker
must be running.

## First-time setup

The Gradle wrapper isn't checked in yet. Either let IntelliJ generate it when you open the
project (it will offer to import as a Gradle project), or:

```bash
gradle wrapper --gradle-version 8.14
```

Two leftovers from the original IntelliJ non-Gradle project should be deleted:

```bash
rm src/Main.java Ranko.iml
```

Then re-import: **File → Close Project**, reopen the folder, and IntelliJ will pick up
`build.gradle.kts` and configure it as a Gradle project.

## Layout

```
src/main/java/com/ranko/
├── RankoApplication.java
├── identity/            users — the one table everything else references
└── shared/Ids.java      single place identifiers are minted

src/main/resources/
├── application.yml
└── db/migration/        Flyway. Never edit an applied migration; add a new one.

src/test/java/com/ranko/
└── support/             IntegrationTest annotation + Testcontainers config
```

## Conventions

- **Flyway owns the schema.** `ddl-auto: validate` in every profile. Hibernate verifies its
  mappings match and refuses to start on drift.
- **Money is `BIGINT` minor units.** Never `double`, never `float`. (Arrives in V2.)
- **Every instant is `timestamptz` and `java.time.Instant`.** Never `LocalDateTime`.
- **IDs are assigned by the application**, not the database — see `Ids`.
- **Constraints get tests.** If correctness depends on a unique index, there is a test that
  asserts violating it actually throws.
