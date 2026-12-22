# Pre-registering crews for event applications

Deploy the backend before the matching web client. Atlas adds `crews.unmanaged` with a
false default, preserving existing crews even if their captain or requester is absent.
Use the existing backup, dry-run, apply, convergence and Hibernate validation checks.
No catalog data is loaded on startup.

## Register the approved directory

1. Reconcile the roster with existing crews and the active school catalog. In **크루 생성 검토**
   open **크루장 없이 크루 사전 등록** and paste up to 100 rows of crew name and optional
   school name separated by a tab or comma. Use the exact catalog spelling. Verify the
   intended schools before submitting. A linked school grants eligibility for school-linked
   events to anyone who joins, without separate proof of school attendance.
2. The developer-only `POST /api/admin/crews/unmanaged` accepts, for example,
   `{"crews":[{"name":"Example","schoolId":12}]}`. It returns only newly created rows.
   The batch skips same-school names and existing unlinked names. An entry without a
   school skips any existing namesake. Resolve skipped names manually. A failed batch
   rolls back. Avoid concurrent imports, especially for names without schools.
3. Check **운영 전** and verify school links. Each crew is visible and approved with no
   requester, captain or manager. The season house starts inactive. Regular self-service
   creation still gives the creator captain access for a new crew.

## Admission and activation

An active account may join via the existing crew search application endpoint.
The first applicant also gets only the member role. The one-active-crew limit, event
visibility, invitations, application windows, quotas and consent rules still apply.
Unmanaged membership is self-declared. The member roster is restricted, and no initial
season pass is issued for these admissions.

After the captain contacts support, verify their identity and authority outside the
application. Ask them to join the existing crew, check the account and crew codes,
then use **사용자 권한 → 크루장**. The existing developer role endpoint locks the crew,
promotes the active member and starts managed operation in the same transaction.
New applications now require approval by default. The crew ID, school, memberships
and event applications remain in place. Confirm the roster before opening the season
house or assigning passes. Activation does not issue retroactive passes or open booking.
Verify access with an ordinary account and the captain in staging before production.
