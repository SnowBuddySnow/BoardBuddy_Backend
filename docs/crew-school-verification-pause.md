# Temporary crew school-verification pause

Mandatory school-email verification is globally paused by default while verification is being prepared. This applies to every school, including crews whose saved `schoolVerificationRequired` preference is true.

- A correct PIN lets an unverified applicant request membership. A captain or manager can approve the pending application.
- PIN checks, existing-membership checks and manager authorization still apply. Optional verified-school automatic joining keeps its existing eligibility checks.
- Crew and discovery responses return the effective `schoolVerificationRequired: false`, `schoolVerificationEnforcementEnabled: false` and the saved `configuredSchoolVerificationRequired` preference.
- Settings updates cannot enable the requirement during the pause; saved preferences remain available for a future rollout. No data rewrite or schema change is required.

`CREW_SCHOOL_VERIFICATION_ENFORCED` defaults to `false` in Spring and Docker Compose. Set it to `true` and restart only after the verification flow and school-domain mappings are ready and reactivation has been approved. Apply and verify this change in staging first; production is a separate release.

Validation: unit tests cover explicitly enabled enforcement. MySQL HTTP integration tests cover the default pause across multiple schools, pending application, manager approval and preservation of the saved preference.
