# Changelog

Notable BoardBuddy Backend changes are recorded here. Versions follow Semantic Versioning.

## [1.0.0] - 2026-08-01

### Added

- Normalized account, crew, reservation, event, and organizer-group persistence with an Atlas-managed declarative MySQL schema.
- Crew and organizer-group permission models, including additive event-manager assignments.
- Event application opening times, per-crew limits, participant payment status and manager memo.
- Protected participant chat access, notifications, phone verification, and social-account linking.
- School management with KUSBF affiliation derived from an approved school association.
- Web-compatible current-user, crew membership, guest, calendar, and reservation teaching APIs.
- Refresh tokens for persistent web sessions.

### Changed

- Renamed the party domain to event and consolidated event permission routes.
- Replaced legacy reservation locking with database optimistic locking.
- Hardened production authentication and runtime configuration checks.

### Fixed

- Concurrent social-account registration and phone-delivery integration failures.
- Event permission contracts and production startup configuration regressions.

## [0.5.x] - 2025

- Previous closed-beta series.
