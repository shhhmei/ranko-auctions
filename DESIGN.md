# Ranko — Sealed-Bid Second-Price Auctions

Design doc. Java 21 / Spring Boot / Hibernate / Postgres, with a transactional outbox
driving an event pipeline.

---

## 1. What makes this problem interesting

A second-price (Vickrey) auction: highest bidder wins, but pays the **second-highest**
bid. Bids are **sealed** — nobody sees any other bid until the auction closes.

Two properties fall out of that, and they're what the architecture has to protect:

**Sealing is a security property, not a UI decision.** In an English auction the current
price is public and the DB is just a ledger. Here, "nobody can see the bids" has to hold
against a leaky API endpoint, a log line, an admin dashboard, an event payload that got
consumed by the wrong service, and — at the strict end — the operator themselves. Most of
the design decisions below trace back to this.

**Settlement is a pure function.** Given the set of bids, computing (winner, clearing
price) is deterministic and side-effect-free. That's the crown jewel of the codebase:
keep it as a framework-free function, test it exhaustively, and let everything else be
plumbing around it.

A pleasant side effect: sniping doesn't exist. There's no incentive to bid at the last
second, so you don't need soft-close / auto-extend logic. Truthful bidding is dominant
strategy, which is the whole point of Vickrey.

---

## 2. Stack recommendation

| Choice | Recommendation | Why |
|---|---|---|
| Language | **Java 21** | Records for events/DTOs, sealed interfaces for outcomes, pattern matching in settlement logic, virtual threads for free I/O concurrency. |
| Framework | **Spring Boot 4.1** | You want `@Transactional`, `@Scheduled`, Spring Data, and a drop-in Kafka story later. Fighting this is not the interesting part of the project. 3.x is EOL as of June 2026 — see the version note below. |
| ORM | **Hibernate 7** via Spring Data JPA | As requested; comes with Boot 4. §6 covers the traps. |
| Database | **PostgreSQL 17** | See below. |
| Migrations | **Flyway** | Versioned SQL. `ddl-auto: validate` everywhere, always. |
| Build | **Gradle (Kotlin DSL)** | Better incremental builds; fine to use Maven if you prefer. |
| Tests | **JUnit 5 + Testcontainers + jqwik** | Real Postgres in tests. Property-based tests for settlement. |
| Frontend (P1) | **Thymeleaf** | Server-rendered, no build step. Swap for React later once the API stabilizes. |

### Why Postgres specifically

Not just "it's the default." Three features you will directly use:

1. **`SELECT ... FOR UPDATE SKIP LOCKED`** — makes the outbox relay and the auction-closer
   safe to run on multiple app instances with zero coordination. This is the single
   biggest reason.
2. **`jsonb`** — outbox event payloads are heterogeneous. Storing them as `jsonb` means
   you can query and debug the event log directly in psql.
3. **`timestamptz` + transactional DDL** — correct time handling and migrations that roll
   back cleanly when they fail.

Alternatives, honestly:
- **MySQL 8** — workable. `SKIP LOCKED` exists. JSON support is weaker, no partial indexes.
  No real reason to prefer it here.
- **H2 in-memory** — fine for a throwaway spike, but do **not** use it as your test DB
  while targeting Postgres. Dialect drift will let bugs through (`SKIP LOCKED` semantics,
  `jsonb`, sequence behavior). Use Testcontainers instead.
- **SQLite** — no. Single-writer, and you're specifically building concurrent bid handling.

Dev setup: Postgres in Docker Compose. Tests: Testcontainers spins up a real one.

> **Version note (Aug 2026):** the entire Spring Boot 3.x line reached open-source EOL on
> 30 June 2026, so this project targets **Spring Boot 4.1** (Spring Framework 7, Java 17+).
> Most 3.x tutorials still apply, but two things differ: Jackson 3 (`tools.jackson.*`)
> replaces Jackson 2, and the framework modules were reorganised. Worth knowing before you
> paste in a Stack Overflow answer from 2024.

---

## 3. Domain model

### Entities

```
users            id, email, display_name, role, created_at
artworks         id, artist_id → users, title, description, medium,
                 dimensions, year_created, created_at
artwork_images   id, artwork_id, storage_key, ordinal
auctions         id, artwork_id, status, opens_at, ends_at,
                 reserve_price_cents, currency, sealed_at, settled_at, version
bids             id, auction_id, bidder_id, amount_cents, client_bid_id,
                 placed_at, status
auction_results  auction_id (PK), winning_bid_id, winner_id,
                 clearing_price_cents, bid_count, determined_at
outbox           id, aggregate_type, aggregate_id, event_type,
                 payload (jsonb), occurred_at, published_at
processed_events event_id (PK), consumer, processed_at
```

### Auction lifecycle

```
DRAFT → SCHEDULED → OPEN → SEALED → SETTLED
                              ↓
                          CANCELLED
```

`SEALED` is a distinct state from `SETTLED` on purpose: the moment bidding stops is not
the moment the winner is known. Sealing is instant and cheap (flip a flag); settlement is
a separate, retryable step. If settlement crashes halfway, the auction is still correctly
closed and you can retry without reopening bidding.

### Money

Store as `BIGINT` cents. Never floats, never doubles. Wrap in an `@Embeddable` value type:

```java
public record Money(long amountMinor, Currency currency) implements Comparable<Money> { }
```

The compiler then stops you from adding USD to EUR, and from accidentally passing a raw
`long` price into a `long` quantity parameter.

### IDs

UUIDs, **assigned by the application rather than by a Hibernate generator** — see
`com.ranko.shared.Ids`. Two payoffs: bid IDs have to be client-generatable anyway for
idempotency (§5), and an entity holds a stable ID from construction, which makes ID-based
`equals`/`hashCode` safe instead of a "null until flush" trap.

Currently UUIDv4. Move to **UUIDv7** (time-ordered, much better B-tree locality on a
high-insert table like `bids`) once `bids` is real — a one-line change inside `Ids`.

---

## 4. The sealing problem — pick your rigor level

This is the design axis that most affects how impressive the project is. Three tiers:

**Tier 1 — Trust the server (start here).**
Amounts stored in plaintext. Sealing enforced by discipline: no read endpoint exposes bid
amounts while `status = OPEN`, and amounts never appear in event payloads or logs. Enforce
with an ArchUnit rule and an integration test that hits every auction endpoint mid-auction
and asserts no amount leaks. Honest tier for a portfolio project — just be explicit in your
README that the operator is trusted.

**Tier 2 — Encrypt at rest per auction (the good middle).**
Client sends the amount over TLS; the server encrypts it with a per-auction data key
(envelope encryption: DEK wrapped by a master key) before writing. `bids.amount_cents`
becomes `amount_ciphertext BYTEA`. Decryption happens only inside the settlement handler.
A dump of the `bids` table is now useless. Behind a `BidCipher` interface so Phase 1 can be
a no-op impl and Phase 6 swaps in real crypto without touching the domain.

**Tier 3 — Commit–reveal.**
Client sends `SHA256(amount ‖ nonce)` during bidding; after close, bidders return to reveal.
The server genuinely cannot see bids. Real cost: bidders who never come back to reveal, so
you need forfeit rules and a deposit. Cryptographically strongest, worst UX. Interesting to
*discuss* in the README; probably don't build it.

**Recommendation:** build Tier 1, structure for Tier 2, write up Tier 3 as considered-and-rejected.

---

## 5. Event architecture

### Commands vs. events — get this right up front

You described the frontend firing an event on each bid. Worth a small correction that will
save you architectural pain: **what a client sends is a command, not an event.**

- `PlaceBid` is a *command* — a request, imperative, may be rejected.
- `BidPlaced` is an *event* — a fact, past tense, already happened, cannot be rejected.

A client must never be able to emit `BidPlaced`, because that would let it assert a fact it
has no authority to assert (that a valid bid exists). The backend validates the command and
*then* emits the event. Keep the naming honest and the trust boundary stays obvious.

### The dual-write problem, and the outbox

The naive flow — insert the bid, then publish to a broker — has a hole. If the publish fails
after the DB commit, you have a bid nobody was notified about. If you publish first and the
DB fails, you announced a bid that doesn't exist. There is no ordering of two systems that
fixes this.

**Transactional outbox:** write the event into an `outbox` table *in the same transaction*
as the bid insert. One commit, atomic. A separate relay polls the outbox and publishes.
Worst case is now duplicate delivery (at-least-once), which consumers handle via
idempotency — a much easier problem than lost messages.

### "Why not just have the relay poll the `bids` table?"

Reasonable instinct — add `published_at` to `bids`, poll for nulls, skip the extra table. It
works fine for `BidPlaced` and then falls over:

1. **It only handles inserts.** `AuctionSealed` and `AuctionSettled` are state transitions on
   an existing row, not new rows. Relaying those needs one nullable timestamp column per
   event type per table. You'd build the outbox anyway and maintain two mechanisms.
2. **Rows hold current state; events hold what was true at commit time.** If bids are
   revisable (§7), the relay may read a row *after* a revision and publish an event
   describing a moment that never existed. The outbox freezes the payload at commit.
3. **It drags the relay inside the sealing boundary.** `BidPlaced` deliberately carries no
   amount. Polling `bids` directly means a background component whose job is to scan every
   sealed bid row — a fresh place for amounts to leak into logs, metrics, or a debug
   endpoint. A relay over outbox rows can't leak what it never read.

Minor, but real: the outbox gives a single global sequence across aggregate types, and its
rows are deletable after publish, whereas `bids` is permanent.

The version of this idea that *does* work is **CDC** (Debezium on the Postgres WAL) — no
poller, and it handles updates. The cost is that events become row-shaped, so a schema
change is a breaking event-contract change. Which is why teams running Debezium usually
point it at an outbox table.

### Bid flow, concretely

```
POST /api/auctions/{id}/bids
Body: { clientBidId: <uuid>, amountCents: 45000 }

  BidController — validate shape, authenticate
        ↓
  PlaceBidHandler — single @Transactional
        1. load auction, assert status=OPEN and now < ends_at
        2. validate amount ≥ 1, currency matches
        3. INSERT INTO bids (...)          ← unique on (auction_id, client_bid_id)
        4. INSERT INTO outbox (...)        ← event BidPlaced, NO AMOUNT in payload
        5. COMMIT
        ↓
  201 Created { bidId, status: ACCEPTED, placedAt }
```

Note step 4: **the event payload deliberately excludes the amount.** The sealing property
has to survive into the event stream, or the first consumer you add leaks it. Event carries
`{auctionId, bidId, bidderId, occurredAt}` and nothing more.

Note also that validation is **synchronous**. The client gets a real accept/reject on the
HTTP response. Don't make them poll an async status endpoint to find out whether their bid
was valid — that's async for its own sake. Events drive *side effects* (emails, counters,
projections), not the primary response.

### Relay and consumers

```java
@Scheduled(fixedDelay = 200)
@Transactional
void relay() {
    var batch = outbox.claimUnpublished(100);  // FOR UPDATE SKIP LOCKED
    for (var e : batch) { bus.publish(e); e.markPublished(); }
}
```

`SKIP LOCKED` means N app instances can run this concurrently and never collide, without
a leader election or a distributed lock. Phase 2's `bus` is Spring's
`ApplicationEventPublisher`; Phase 7 swaps in `KafkaTemplate`. Same interface, config change.

Consumers of `BidPlaced`: send a "your bid is recorded" receipt; increment a public bid
counter ("14 bids placed" — count is safe to show, amounts are not).

### Closing and settlement

```
AuctionCloser  @Scheduled(every 10s)
  SELECT ... WHERE status='OPEN' AND ends_at <= now() FOR UPDATE SKIP LOCKED
  → status = SEALED, emit AuctionSealed

SettlementHandler  consumes AuctionSealed
  → load all bids, decrypt, run SecondPriceCalculator
  → write auction_results, status = SETTLED
  → emit AuctionSettled { winnerId, clearingPriceCents }

Consumers: notify winner, notify losers, notify artist, initiate payment capture
```

### Idempotency, both directions

- **Inbound:** `UNIQUE (auction_id, client_bid_id)`. A client retry or double-click hits the
  constraint; catch it and return the existing bid with 200. Double-submitting is impossible
  by construction, not by luck.
- **Outbound:** consumers record `(event_id, consumer_name)` in `processed_events` inside
  their own transaction. At-least-once delivery becomes effectively-once processing.

---

## 6. Hibernate specifics — the traps

These are the ones that will actually bite you:

- **Do not map `Auction.bids` as `@OneToMany`.** It's tempting and it's a landmine: any
  code that touches `auction.getBids()` on a hot auction pulls every bid into memory.
  Model the relationship one-directional (`Bid.auction`) and query via
  `BidRepository.findByAuctionId(...)`. Aggregate boundaries in DDD terms — the collection
  is unbounded, so it doesn't belong inside the aggregate.
- **`@Version` on `Auction`** for optimistic locking on state transitions. Bid inserts don't
  contend on the auction row (they're inserts, not updates), so you don't need pessimistic
  locks on the happy path — which is exactly why this design scales under a bid storm.
- **`ddl-auto: validate`** in every profile including local. Flyway owns the schema; Hibernate
  only checks that it matches. `update` will silently diverge dev from prod.
- **`@Enumerated(EnumType.STRING)`** always. Ordinal enums break the day you reorder a constant.
- **`Instant` mapped to `timestamptz`.** Never `LocalDateTime` for auction times — you will
  get a timezone bug at close time, and it will be at the worst possible moment.
- **N+1 on auction listings.** Use `@EntityGraph` or explicit join fetch for the
  artwork + artist + primary image on the browse page.
- **Keep the domain layer framework-free.** `SecondPriceCalculator` should not import
  `jakarta.persistence` or anything from Spring. Enforce with ArchUnit.

---

## 7. Settlement rules — decide these explicitly

The calculator is ~40 lines. The edge cases are where the real thinking is, and every one
of these is a product decision, not a technical one:

| Case | Rule |
|---|---|
| Zero bids | No sale. |
| All bids below reserve | No sale. |
| Exactly one bid ≥ reserve | Winner pays the **reserve price**, not their own bid. (Charging their own bid breaks truthfulness — bidders would shade down if they suspected they were alone.) |
| Second-highest below reserve | Winner pays the **reserve**. Reserve acts as a floor on the clearing price. |
| Tie for highest | Earliest `placed_at` wins; pays that same amount (the second price *is* their bid). Consider whether ties should instead be a coin flip. |
| Bidder submits twice | Decide: last-bid-wins, highest-wins, or reject. **Recommend last-bid-wins with full history retained** — bids table stays append-only, a `latest per bidder` view feeds settlement. |
| Winner defaults | Offer to second-highest at third price, or relist. Phase 8+. |

Shape it as a sealed interface so the compiler forces you to handle every case:

```java
public sealed interface Outcome {
    record Sold(BidId winningBid, UserId winner, Money clearingPrice, int bidCount) implements Outcome {}
    record NoSale(NoSaleReason reason, int bidCount) implements Outcome {}
}
```

**Property-based tests** (jqwik) are unusually well-suited here. For any random set of bids:
- the winner is always the bidder with the maximum amount
- clearing price ≤ winning bid, always
- clearing price ≥ second-highest bid, always
- clearing price ≥ reserve whenever a sale occurred
- adding a bid strictly below the current second price never changes the outcome

That last one is the economically meaningful invariant, and it's the kind of test that
makes a portfolio project stand out.

---

## 8. Package layout

Package-by-feature, with a framework-free core:

```
com.ranko
├── auction
│   ├── domain/         Auction, AuctionStatus, Money, SecondPriceCalculator, Outcome
│   │                   ← zero framework imports. Plain Java. Pure functions.
│   ├── application/    PlaceBidHandler, CloseAuctionsJob, SettleAuctionHandler
│   │                   ← @Transactional lives here, orchestration only
│   └── adapter
│       ├── web/        AuctionController, BidController, request/response records
│       ├── persistence/ JPA entities, Spring Data repositories
│       └── events/     event records, consumers
├── artwork/            same shape
├── identity/           users, auth
└── shared
    ├── outbox/         OutboxEntry, OutboxRelay, EventBus interface
    ├── money/
    └── crypto/         BidCipher interface (+ NoOp and Envelope impls)
```

The dependency rule: `domain` imports nothing; `application` imports `domain`; `adapter`
imports both. Never the reverse. One ArchUnit test enforces the whole thing.

---

## 9. Build order

Each phase ends with something that runs.

**Phase 0 — Skeleton ✅ done**
Gradle + Spring Boot 4.1, Docker Compose Postgres, Flyway wired, `/actuator/health` green,
Testcontainers harness. Includes `V1__initial_schema.sql` with the `users` table and a
matching entity — a schema pipeline with zero tables proves nothing, and `ddl-auto=validate`
catching real drift is the thing worth verifying.

**Phase 1 — Bids land in the DB (1–2 days)**
V2 schema (artworks, auctions, bids), JPA entities, `POST /api/auctions/{id}/bids`
synchronous. No events yet. Seed one auction via SQL. Prove it with an integration test,
including a concurrent-bid test.

**Phase 2 — Outbox + event bus (1–2 days)**
`outbox` table, write to it in the bid transaction, `OutboxRelay` with `SKIP LOCKED`,
`EventBus` interface over `ApplicationEventPublisher`. First consumer: a logging bid-receipt
handler. Test that a rolled-back bid leaves no outbox row — that's the whole point of the
pattern and it deserves an explicit test.

**Phase 3 — Closing + settlement (2–3 days)**
`SecondPriceCalculator` with the full test suite, `AuctionCloser` scheduled job,
`SettleAuctionHandler`, `auction_results`. **This is the heart of the project — spend the time
here.**

**Phase 4 — Web UI (2–3 days)**
Thymeleaf: browse auctions, auction detail, place-bid form, results page. Server-rendered,
no build step. Now you can click through the whole flow.

**Phase 5 — Auth (1–2 days)**
Spring Security. Magic-link email or Google OIDC. Bidder identity becomes real, and
"only the artist can create an auction for their artwork" becomes enforceable.

**Phase 6 — Sealing hardening (1–2 days)**
`BidCipher` envelope encryption, plus the leak-detection test suite from §4.

**Phase 7 — Kafka swap (1–2 days)**
Kafka in Compose, `KafkaEventBus implements EventBus`, partition by `auctionId` so per-auction
ordering holds. Consumers move to `@KafkaListener`. Existing tests keep passing against the
in-process bus — that's the payoff for the interface.

**Phase 8 — Real product concerns**
S3/MinIO image uploads, payments, admin tooling, email delivery.

---

## 10. One note on payments

When you get there: second-price auctions fit card pre-authorization unusually well. Place a
**hold** for the bid amount at bid time, then **capture only the clearing price** at
settlement — which is always ≤ the authorized amount. Stripe supports capturing less than
authorized. It solves winner-default risk and gives bidders a concrete reason to trust the
sealed process, since the hold proves they were good for it.

The catch is auth expiry (typically ~7 days), so auction duration has a hard ceiling unless
you re-auth. Worth designing around early rather than discovering late.

---

## 11. Open questions

1. Can bidders revise or withdraw a bid before close? (§7 — affects schema and truthfulness.)
2. Is the bid *count* public during the auction? Count leaks some information, but showing
   "0 bids" vs "20 bids" changes bidder psychology.
3. Are reserve prices public, secret, or optional per-auction?
4. Does the artist see bid details after settlement, or only the clearing price?
5. Physical fulfilment — who handles shipping, and does the platform escrow until delivery?
6. What happens when the winner defaults? (Second-chance offer at third price, or relist?)
