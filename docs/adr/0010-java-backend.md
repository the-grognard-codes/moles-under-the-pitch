# Retain Java and modernize the runtime independently

Status: accepted by the owner on 2026-09-06. Last changed on 2026-10-30. See [Changes](#changes).
Sources: [acceptance](../../.notes/overhaul-analysis/04-technology-and-decisions.md#adr-001-java-backend-modernize-runtime-independently) · [founding ADR consolidation](../specs/adr-founding-records.md) · [#610](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/610)

The server stays in Java, which holds the working rules engine. Its runtime, web server and libraries are upgraded on their own, without a rewrite or a new framework.

## Decision

- **Language and build:** Java and Maven. Java 21 is the only build and runtime baseline.
- **Web server:** embedded Jetty, on a supported 12.x line.
- **Database:** MariaDB through JDBC, with versioned schema setup. Local and test databases are isolated and disposable.

The POMs hold the exact versions: [root](../../pom.xml) and [server](../../ffb-server/pom.xml).

## Alternatives considered

| Alternative | Why not |
| --- | --- |
| Kotlin | It can call Java and could host adapters gradually. It adds a language and tooling without removing the existing architecture. |
| Spring Boot | Reasonable if authentication, administration and web APIs grow substantially. Adopting it is a framework migration. |
| Node.js game server | It would either duplicate the rules or add another service that calls Java. Node.js remains useful for frontend tooling. |
| A different database | Changing the database while the client changes adds a second durability risk. |

## Changes

### 2026-09-11T01:05:50-04:00 — Web server

- **Changed:** embedded Jetty moved to 12.1.13.
- **Previously:** Jetty 9.4.0.v20161208, with 12.x as the first candidate, to be tested before public deployment.
- **Why:** Jetty 9.4 had reached end of life.
- **Source:** [commit `ec7dd2e35`](https://github.com/the-grognard-codes/moles-under-the-pitch/commit/ec7dd2e35)

### 2026-10-30T10:52:46-04:00 — Java baseline

- **Changed:** Java 21 is the sole build and runtime baseline.
- **Previously:** Java 21 was the target for the new server runtime, and the Java 8 baseline was kept for comparison during migration.
- **Why:** the owner accepted the Java 21 evidence, which ended the comparison period.
- **Source:** [Java 21 baseline outcome](../specs/java21-baseline-outcome.md)

### 2026-12-16T03:57:58Z — Layout

- **Changed:** the body now states the current decision, and earlier text moved here. No decision changed.
- **Previously:** [the full earlier text](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/4108cd2d5165759583e5e13045d46d56da7e655a/docs/adr/0010-java-backend.md)
- **Why:** the maintainer asked for ADRs that read as current references, with their history at the bottom.
- **Source:** [PR #783](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/783)
