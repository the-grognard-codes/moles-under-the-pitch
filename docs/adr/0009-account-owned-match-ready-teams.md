---
status: accepted
---

# Account-owned, match-ready teams use server rules

Status: accepted. Last changed on 2026-12-20. See [Changes](#changes).

The React team builder uses the versioned server catalog. Browser calculations provide provisional guidance. One authoritative server validator checks drafts, saves and match entry. Each saved team belongs to one internal account ID. See the [team builder contract](../team-builder-contract.md).

## Decision and boundaries

- **Catalog selection.** Teams must resolve a new draft or any existing saved team through its read-only catalog lookup, keyed by ruleset and catalog version. Use the draft's selection or the values stored in the saved team envelope for formats 1–4. Resolve these values without requiring a match. Reject inconsistent metadata and preserve owner access, supported editing and the existing read-only and migration rules. An unavailable historical catalog must never silently resolve to a newer version.
- **Ownership.** Shared Teams owns the lookup contract and validation flow. Ruleset-specific catalogs and validators supply roster data, cost and legality through Teams interfaces. Keep saved teams and frozen match teams in versioned representations independent of browser responses.
- **Validity and competition eligibility.** A saved team's validity comes from its catalog. Eligibility for each match also depends on the competition configuration and play settings that the application [freezes at match creation](0015-engine-separation.md#match-configuration-ownership). A later league change can make a valid team ineligible for a new match. The team stays editable under its catalog, and an existing invitation retains its original terms.
- **Match entry.** On creation and join, the application verifies ownership, the selected team revision and the right to enter. Teams validates each selection with the same frozen competition configuration and applicable play settings, then returns a match team for the application to persist. Later changes to the saved team leave its frozen match team intact.

BB2025 and its standard mode are the production choices. Keep the team creation screen and defer ruleset, game mode and league selectors. Implement versioned lookup for drafts and existing saved teams in the [engine separation work](0015-engine-separation.md#team-validity-and-competition-eligibility).

## Changes

### 2026-12-20T06:57:01Z — Catalog selection and match eligibility

- **Changed:** Teams resolves catalogs for drafts and every saved-team format by ruleset and version. Team validity and eligibility under frozen competition settings are separate checks. Ruleset, game mode and league selectors are deferred.
- **Previously:** The decision used a common server catalog for drafts, saves and match entry, with one BB2025 exhibition preset. [Earlier ADR](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/a989d3aec887364056124594ab448b8790ac8a6d/docs/adr/0009-account-owned-match-ready-teams.md)
- **Why:** A competition can change entry requirements independently of roster data and after an invitation is created. Saving and editing need the correct catalog even without a match.
- **Source:** [maintainer acceptance](../specs/game-engine-review-adr.md#maintainer-acceptance)
