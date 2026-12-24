# Testing DA Search Case API

## Choose a test layer

Start with the failure the test should catch. Choose the smallest boundary that can expose it.
Use more than one layer for a journey when each test catches a different failure.

| Layer | When to use it | Current DA Search coverage |
| --- | --- | --- |
| Unit (`test`) | Exercise business rules, retries and error handling directly when the failure can be reproduced in one class. | [`DraftCreationServiceTest`](../src/test/java/uk/gov/hmcts/reform/divsearch/draft/DraftCreationServiceTest.java) checks creator-grant retry and pending access. [`ActiveDraftDiscoveryTest`](../src/test/java/uk/gov/hmcts/reform/divsearch/draft/ActiveDraftDiscoveryTest.java) checks discovery and restart outcomes. [`DraftActionsTest`](../src/test/java/uk/gov/hmcts/reform/divsearch/draft/DraftActionsTest.java) checks read-back after an unconfirmed event submission. |
| CCD definition (`test`) | Check the generated definition when changing case or event states, role or field grants, or callback URLs. Check both regular and preview definitions. | [`DivSearchDefinitionPermissionsTest`](../src/test/java/uk/gov/hmcts/reform/divsearch/DivSearchDefinitionPermissionsTest.java) checks generated states, grants and callback wiring for `DIV_SEARCH` and `DIV_SEARCH-47`. |
| Spring HTTP (`test`) | Use the real Spring route when the failure depends on MVC routing, IDAM or S2S validation, or the HTTP status and response body. Stub outbound services to control the failure. | [`DraftEndpointTest`](../src/test/java/uk/gov/hmcts/reform/divsearch/DraftEndpointTest.java) covers draft authentication and responses. [`CcdCallbackHttpTest`](../src/test/java/uk/gov/hmcts/reform/divsearch/CcdCallbackHttpTest.java) covers SDK callback routing, authentication and responses. [`ApplicationHttpTest`](../src/test/java/uk/gov/hmcts/reform/divsearch/ApplicationHttpTest.java) covers monitoring, shared response handling and CCD client wiring. |
| Local CCD journey (`cftlibTest`) | Use a representative journey when the failure depends on interaction with CCD or CDAM. Start and submit the event through CCD and read back the saved result where relevant. | [`DraftCreationAndAccessTest`](../src/cftlibTest/java/uk/gov/hmcts/reform/divsearch/DraftCreationAndAccessTest.java) covers draft creation, audit and requester access through CCD, including who can request payment. [`PaymentAndSubmissionTest`](../src/cftlibTest/java/uk/gov/hmcts/reform/divsearch/PaymentAndSubmissionTest.java) covers payment retries and copy submission through local CCD and CDAM. |
| Deployed functional (`functional`) | Check routing, service identity or permissions that depend on the target environment. Use approved synthetic fixtures and test credentials for authenticated checks. | [`FunctionalApiTest`](../src/functionalTest/java/uk/gov/hmcts/reform/divsearch/FunctionalApiTest.java) currently checks that the deployed callback and `/info` reject unauthenticated requests with `401`. |
| Deployed smoke (`smoke`) | Check that the deployed API is live. | [`HealthSmokeTest`](../src/functionalTest/java/uk/gov/hmcts/reform/divsearch/smoke/HealthSmokeTest.java) checks that `/health` reports `UP`. |

## Run the checks

```sh
./gradlew spotlessCheck check generateCCDConfig bootJar
```

The command checks the code and documentation, compiles the importer, runs CFTLib, generates the definition and packages the application. Jenkins runs the same Gradle `check` task. Use `./gradlew cftlibTest` to rerun only the centralised CCD integration. For documentation-only changes, run `./gradlew checkDocs`. For the packaged API health check, use the [standalone walkthrough](local-development.md#run-the-standalone-api).

The CFTLib task runs the HTTP-based [`DraftCreationAndAccessTest`](../src/cftlibTest/java/uk/gov/hmcts/reform/divsearch/DraftCreationAndAccessTest.java) and [`PaymentAndSubmissionTest`](../src/cftlibTest/java/uk/gov/hmcts/reform/divsearch/PaymentAndSubmissionTest.java) suites. It starts the local stack with the casework and organisation management UIs disabled. Use the [local startup prerequisites](local-development.md) and keep `lsof` on `PATH`.

If a verified `bootWithCCD` session from this checkout is running, `cftlibTest` stops it and waits for its ports to clear before starting the test stack. The original `bootWithCCD` terminal can report exit code 143 when it receives the shutdown signal. If another checkout, a concurrent test or a standalone process owns a required port, the task reports the conflict and leaves the owner running. See [startup troubleshooting](local-development.md#troubleshoot-startup) for how to free the port.

## Run mutation testing

Run focused PIT when changing behaviour, validation or authorisation, or tests of those rules.
Select the production classes that own the rule and include classes that share responsibility
for it. For example, to check case search validation, select both CCD search models.

```sh
./gradlew pitest -PpitestClasses=uk.gov.hmcts.reform.divsearch.ccd.model.CaseSearch,uk.gov.hmcts.reform.divsearch.ccd.model.CaseSearchRequest
```

Pass one or more fully qualified class names separated by commas. Quote the property argument
when using a package pattern such as `'-PpitestClasses=uk.gov.hmcts.reform.divsearch.draft.*'`.
The `src/test` suites stay eligible, including unit, Spring HTTP and CCD definition tests
in other packages. The focused score measures the selected classes and helps identify
weak assertions and code that tests do not reach. Focused runs have no score thresholds.
Look for `index.html` and `mutations.xml` under `build/reports/pitest-focused/`.

Run app-wide mutation testing only when explicitly requested.

```sh
./gradlew pitest
```

The full run mutates the main source set and requires a 90% mutation score across all
generated mutants. It has no minimum line coverage or test strength. Its `index.html`
and `mutations.xml` are under `build/reports/pitest/`. Both modes run on demand. Continue
to run the relevant regular Gradle, CFTLib, CCD read-back and deployed checks.

In **How was it verified?**, record the command and production scope, mutation score and
outcome counts, meaningful survivors or coverage gaps, and the report paths. Use the
focused report to decide which changed behaviours need stronger tests.

## Compiler and coverage checks

All Java source sets compile with `-Xlint:unchecked` and `-Werror`. Gradle `check` requires at least 90% line coverage of the main application code, combining the unit and Spring HTTP tests in `test` with the local CCD integration tests in `cftlibTest`.

Run `./gradlew jacocoTestReport` with the local CFTLib prerequisites to generate the combined HTML and XML reports under `build/reports/jacoco/test/`. The Sonar task uses the same XML report.

### Changed-line coverage

Aim for at least 90% coverage of executable application lines added or changed relative to the
pull request's base branch. Use the combined JaCoCo line coverage report to check those lines.
Record the result and explain any shortfall in **How was it verified?**. Exercise the important
outcomes of changed branches, including failure paths and access checks where relevant.

Changed-line coverage is a review expectation.

## What the CFTLib tests prove

### Draft creation and access

1. The local system-update user starts and submits `create-draft` through CCD Data Store with the requester's IDAM ID in `on_behalf_of_id`. The about-to-submit callback validates the forwarded IDAM token for the system-update user and the `ccd_data` service token.
2. The test reads the case back in `DIVORCE` as a `Draft` and verifies `callbackMarker=callback-executed`. The superuser’s History tab shows the requester on the creation audit record and the system-update user as the proxy.
3. A separate CFTLib `CASE` role-assignment fixture grants `[CREATOR]` on that case. The test uses two real local IDAM tokens to confirm each requester can act on their own case only. Neither requester has the IDAM `citizen` role.
4. CCD lets the creator read progress and run citizen events on their assigned case. The tests reject those events from another requester and reject provider and submission events from the creator. The system-update user can read the saved payment intent.

A separate end-to-end scenario verifies that `POST /drafts` rejects a requester bearer token on its own and accepts it alongside the local frontend S2S token. It verifies the real CCD create and case-access requests by reading the case as that requester, checking that the other requester is denied, and inspecting the creation audit. The draft service unit tests verify that a transient grant failure retries only the grant and that a grant denied by CCD after creation reports pending access.

The frontend fixture scenario signs in as a user with only the IDAM `citizen` role. CCD denies direct draft creation for that user. The user can create a draft through `POST /drafts` with the frontend S2S token and read it through the resulting `[CREATOR]` grant.

[`DraftJourneyTest`](../src/cftlibTest/java/uk/gov/hmcts/reform/divsearch/DraftJourneyTest.java)
checks CCD authorisation, repeated matches, misses and errors, and stale confirmation on one
draft. It verifies the citizen actor in CCD History, retry without duplication, limited cancelled
case read-back and a distinct draft for the next search. Unresolved intent or an in-progress
payment blocks cancellation, which becomes available again after a confirmed failure.

The payment intent test gives two requesters `[CREATOR]` on different `AwaitingPayment` cases. Each can start the event on their own case. CCD denies the other requester at both start and submission, and the test reads the case back before successfully submitting as its owner.

### Active draft recovery

[`ActiveDraftRecoveryTest`](../src/cftlibTest/java/uk/gov/hmcts/reform/divsearch/ActiveDraftRecoveryTest.java)
uses CCD search and fresh citizen tokens to check indexed matches, payment flags and
requester isolation. Two requesters with broader Divorce read access can still recover
only their `[CREATOR]`-assigned drafts. The tests verify selection of the most
recently modified draft across two active requests and that cancelled requests disappear after
indexing. The copy-submission journey
verifies that a previously discoverable paid request disappears after submission. Service
tests distinguish an empty search from an incomplete or unavailable result.
Restart tests exercise exclusion of an authoritatively cancelled reference before ranking
and reject exclusions that the same requester cannot verify in CCD.
Use the Docker CFTLib default or a separately provisioned real Elasticsearch instance to test
indexing. The process-mode stub reads the database directly and cannot demonstrate indexing delay.

### Payment and completion

The payment and completion tests use a synthetic system-update user with the `caseworker-divorce-systemupdate` role to record provider data and send the copy notification. The citizen runs search, confirmation and payment intent. The tests verify that confirmation binds the matched pair and that later events preserve it. The tests reject attempts without a service request, verify safe replays of the original service request reference and reject replacements. An unconfirmed payment stays `inProgress`. A confirmed failure allows a retry with the same service request and a new attempt reference. Read-back verifies each attempt's row and timestamps, that replays preserve the saved history, and that stale outcomes and reused references are rejected. The outcome tests also reject replacing a confirmed failure with a different failure or with success for the same attempt, and read back the saved row and timestamps.

The older-case scenario removes the attempt collection from a test case’s saved CCD data
after recording a declined payment. It verifies that a retry reuses the service request and
records both the original failed attempt and the new in-progress attempt.

The completion test reads the case back after CCD rejects notification without a stored copy
or an accepted send record and verifies that payment success is still recorded. It uploads the
copy to local CDAM and downloads it as the system-update user. The requester can read in
`Draft` and `AwaitingPayment`. At `Completed`, CCD denies requests to the direct case-read
and case-view endpoints and denies the document download even with the same `[CREATOR]`
assignment. The case-view response gives the superuser read-only access and includes
the saved notification record.

The [local payment simulation test](../src/cftlibTest/java/uk/gov/hmcts/reform/divsearch/LocalPaymentSimulationTest.java)
runs the frontend-facing endpoint through real CCD and local CDAM. It checks History, saved
payment and notification data, safe replay by the original requester and denial for other
requesters and services. It also starts from an already recorded synthetic attempt and
checks that the simulator finishes it without opening another attempt.

The [generated permissions test](../src/test/java/uk/gov/hmcts/reform/divsearch/DivSearchDefinitionPermissionsTest.java) runs under `check`. It asserts the exact case type, event, state and field permissions and the fields exposed by each event for both the regular and PR preview definitions. The [focused callback tests](../src/test/java/uk/gov/hmcts/reform/divsearch/DivSearchEventCallbackTest.java) exercise draft initialisation, cancellation guards and preservation of saved data, a blank payment reference, incomplete document metadata and older saved cases missing required data.

A passing read-back confirms that CCD invoked the DA Search callback and persisted its response. If the test fails before submission, check definition import and local role setup in the CFTLib logs. If submission succeeds but the marker is missing, check the [generated callback URL](contributing/changing-a-ccd-event.md#generate-and-inspect-the-definition) and the handler.

## Check a running deployment

Both tasks use the `functionalTest` source set. The common Jenkins pipeline sets `TEST_URL` to the service's ingress URL. To run the full suite against a locally running image or a deployed service, use:

```sh
TEST_URL=http://localhost:4013 ./gradlew functional
```

- `smoke` runs just the tests in the `smoke` package and checks that `/health` reports `UP`.
- `functional` runs the full source set, including the smoke check, and verifies that the deployed SDK callback and `/info` return `401` to unauthenticated requests. The application tests cover missing and invalid IDAM tokens, the monitoring exceptions, both callback tokens, and valid service identities outside the callback allowlist. Use `cftlibTest` for the full start, submit and read-back through centralised CCD.

## Verify preview wiring and imports

Run `cftlibTest` against `DIV_SEARCH` by default. Run it again with `DIVSEARCH_CASE_TYPE_SUFFIX` set when the task explicitly calls for preview verification. The generated-definition tests continue to cover both case types.

For a preview run, set `DIVSEARCH_CASE_TYPE_SUFFIX` to a numeric PR ID. For a deployed preview check, use the matching value when starting the API and running `functional`.

Use the [local packaging command](deployment.md#package-a-workbook-locally) to verify that the workbook contains the expected case type and callback URL. Rendering and local tests do not use shared CCD credentials.

On an approved Jenkins run, check **High Level Data Setup** for successful access profile registration and import. Expect a workbook such as `ccd-DIV_SEARCH-47-preview.xlsx` for a PR or `ccd-DIV_SEARCH-aat.xlsx` for AAT. To verify shared CCD, use the system-update user to submit `create-draft`, assign the requester separately and use the superuser profile to read the marker. For a PR, run this while the preview release is still available.
