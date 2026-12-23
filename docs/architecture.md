# DA Search Case API architecture

DA Search supplies a CCD definition and handles callbacks. The case type is `DIV_SEARCH`, displayed as **DA Search** under the shared **Family Divorce** jurisdiction (`DIVORCE`).

| Component | Responsibility |
| --- | --- |
| DA Search Case API | Declares the Java case definition and returns event callback data through the CCD SDK. |
| CCD Definition Store | Holds the imported definition, including the event and callback URL. |
| Centralised CCD Data Store | Starts and submits the event, invokes the callback and stores the resulting case data. |
| CFTLib | Runs the local CCD stack and seeds the system-update user, superuser and two requester identities. |

## Ownership

- The HTTP layer validates request input and applies route-specific caller rules. The IDAM and
  S2S interceptors authenticate the user and calling service. [DraftController](../src/main/java/uk/gov/hmcts/reform/divsearch/web/DraftController.java) · [HTTP authentication](configuration.md#http-authentication)
- The draft services coordinate creation and creator assignment, requester actions, and active
  request recovery. [DraftCreationService](../src/main/java/uk/gov/hmcts/reform/divsearch/draft/DraftCreationService.java) · [DraftActions](../src/main/java/uk/gov/hmcts/reform/divsearch/draft/DraftActions.java) · [ActiveDraftDiscovery](../src/main/java/uk/gov/hmcts/reform/divsearch/draft/ActiveDraftDiscovery.java)
- The CCD gateway handles point reads, search, and event start and submission. It reports typed
  failures that the draft services use to decide when to read back saved state. [CcdDraftGateway](../src/main/java/uk/gov/hmcts/reform/divsearch/draft/CcdDraftGateway.java)
- Domain models define shared rules. Event callbacks apply those rules to saved case data. CCD
  enforces the definition’s grants and persists case changes and History. [PaymentStatus](../src/main/java/uk/gov/hmcts/reform/divsearch/ccd/model/PaymentStatus.java)

For cancellation, `DraftController` receives the request and `DraftActions` coordinates the
transition through `CcdDraftGateway`. CCD enforces case and event grants and invokes
`CancelRequest`, which checks the payment rule against the saved case data. If the callback
accepts the event, CCD saves the transition and records it in History. If the outcome of event
submission is ambiguous, `DraftActions` reads the case through the gateway to verify whether
cancellation took effect. [CancelRequest](../src/main/java/uk/gov/hmcts/reform/divsearch/citizen/event/CancelRequest.java)

## Case access

| Profile | Case access | Actions and data |
| --- | --- | --- |
| `caseworker-divorce-systemupdate` | Create, read and update at case type. Read and update in `Draft` and `AwaitingPayment`, read in `Completed` and `Cancelled`. | Creates and assigns a draft. Records the provider’s service request, payment attempts and outcomes, and records the send for the stored copy. Reads internal search and payment history. |
| `caseworker-divorce-superuser` | Read at case type and in all states. | Uses the read-only **Case details** and **History** tabs. Case details show the matched source, payment status and copy-link email record. |
| `[CREATOR]` | Read and update at case type and on the assigned request in `Draft` and `AwaitingPayment`, with read-only access in `Cancelled`. | Records searches, confirms a match, requests payment and cancels when the CCD event permits it. Reads the latest search, confirmed source and payment progress. |

Both regular and preview definitions map `idam:caseworker-divorce-superuser`, `idam:caseworker-divorce-systemupdate` and the `[CREATOR]` case role to their matching access profiles. A requester uses their own authenticated IDAM identity and the case assignment as the source of DA Search access. [Deployment and provisioning](deployment.md#high-level-data-setup)

## Create and assign a draft

1. On the first valid **Find case** submission, the frontend calls `POST /drafts` before running the lookup. Invalid input creates no draft. The frontend sends the requester's IDAM bearer token, its server's `ServiceAuthorization` token and an empty body. DA Search uses the requester ID from UserInfo to submit `create-draft` with `on_behalf_of_id`. CCD records the requester and backend proxy in the creation audit event.
2. CCD forwards the acting identity's IDAM token and its `ccd_data` service token to the callback. After validation, the SDK dispatches to the handler, which initialises the request and returns `callbackMarker=callback-executed`. CCD saves the case in `Draft`.
3. DA Search sends a separate grant request to CCD's case-access endpoint, as SSCS Submit Your Appeal does. CCD assigns `[CREATOR]` to the verified requester on the returned case reference. DA Search returns `201` with `caseReference` once the grant succeeds.
4. CCD allows requester access to the assigned case in `Draft` and `AwaitingPayment` through the `[CREATOR]` state grants. When `send-notification` records the stored copy and the accepted send and transitions the case to `Completed`, CCD denies requester case and document reads even with the assignment still in force. The requester receives the copy through the secure delivery link.

`CcdApi` inherits `startCase` from the shared `CoreCaseDataApi`. Its `createDraftOnBehalfOf` method wraps `CaseDataContent` to add `on_behalf_of_id` for CCD audit attribution. The child Feign client declares its own Jackson 2 decoder to preserve the shared client's response decoding. `CaseAccessApi` remains a separate client for the `[CREATOR]` grant. [CCD client](../src/main/java/uk/gov/hmcts/reform/divsearch/ccd/CcdApi.java)

DA Search caches the system-update user's IDAM bearer token for two hours from the time it is stored. Draft creation verifies the system-update user ID through UserInfo. If UserInfo rejects the token, the request fails and the next request obtains a fresh token. CCD enforces permissions when creating the draft and granting case access. [IDAM service](../src/main/java/uk/gov/hmcts/reform/divsearch/idam/IdamService.java)

Outbound S2S uses a required, shared token generator from the Service Auth client. Application configuration supplies a synthetic fallback and shared environments provide `S2S_SECRET` through Key Vault. The generator's JWT cache refreshes when less than five minutes of token validity remain. [Outbound S2S configuration](../src/main/java/uk/gov/hmcts/reform/divsearch/config/AuthConfiguration.java)

DA Search retries a transient grant failure once on the same case. The draft endpoint returns an `application/problem+json` response with a stable `code` for each known failure.

| Code | Status | Meaning |
| --- | --- | --- |
| `WORKFLOW_UNAVAILABLE` | `503` | DA Search could not authenticate the system-update user in IDAM or lease its outbound S2S token. |
| `DRAFT_CREATION_UNCONFIRMED` | `502` | DA Search could not confirm creation. Check whether CCD saved the draft before repeating creation. |
| `DRAFT_ACCESS_PENDING` | `502` | CCD saved the draft and DA Search could not confirm requester access. Recover the grant on that case before asking the frontend to continue. |

See [deployment prerequisites and recovery](deployment.md#draft-creation-and-case-assignment).

## Recover an active request

`GET /drafts/active` accepts the signed-in requester's IDAM bearer token and the approved frontend
S2S token. It uses the verified IDAM user ID to confirm case-scoped `[CREATOR]` access.
DA Search searches the configured regular or preview case type for `Draft` and
`AwaitingPayment` through CCD's `POST /searchCases?ctid={caseType}` with the requester
token and the Case API's S2S identity. It checks each page of candidate references against the
requester's assignments using CCD's `GET /case-users`. It returns the most recently modified
assigned case, with the higher CCD case reference breaking a tie. The API builds the requester-safe
status from the indexed state, saved match and payment flags.

| Response | Meaning |
| --- | --- |
| `200` | The latest indexed active case assigned to the requester, projected to the requester-safe status. |
| `204` | No active case in the search is assigned to the requester. |
| `503 ACTIVE_DRAFT_LOOKUP_UNAVAILABLE` | CCD search or assignment lookup could not verify the result. Retry recovery before allowing creation. |

Discovery responses use `Cache-Control: no-store`. Search excludes indexed `Cancelled` and
`Completed` states. A recent state or payment change can take time to appear in discovery.
Discovery reports an unavailable lookup if the candidate count changes between pages or the CCD
search window ends before all candidates can be checked. Case reads and actions use current CCD
state and permissions.

After a confirmed cancellation the frontend can include its server-held reference as
`excludeCancelledReference` on the pre-create lookup. The API verifies the requester’s `[CREATOR]`
assignment and reads that case with the requester token. It requires `Cancelled` before filtering
out the reference, so any other assigned active draft can still be selected. An invalid or inaccessible reference returns
`404 REQUEST_NOT_FOUND`, a case in another state returns `409 REQUEST_CONFLICT`, and a
CCD failure returns `503 ACTIVE_DRAFT_LOOKUP_UNAVAILABLE`. Each stops creation. Ordinary
sign-in discovery sends no exclusion.

The index is eventually consistent. A successful empty search cannot rule out a just-created
draft or a case whose creator grant did not complete. The frontend keeps a creation receipt
across sign-out using the verified IDAM subject. It can re-read a known reference with the
requester's token while the index catches up. An unconfirmed creation stays blocked until it
can be resolved. A failed search never triggers replacement creation. Frontend coordination
covers its own concurrent requests. Search followed by create does not enforce uniqueness in CCD.

## Prepare or cancel a request

The frontend reuses the active `Draft` for every valid lookup and sends the case reference and a
search ID. The API uses the requester's IDAM token for CCD reads, event start and event submission.
CCD enforces the case, state and event grants and records the requester as the actor. The
`record-case-search` callback in `citizen.event` uses the `SourceCaseLookup` contract. Its synthetic implementation finds the
reference in the synthetic dataset and records the outcome. A miss or lookup error clears the
current candidate. **Continue and pay** on **Check your answers** confirms the latest recorded match.

| Operation | Behaviour |
| --- | --- |
| `GET /drafts/{caseReference}` | Returns CCD-authorised request status. The requester can read their cancelled request, and CCD denies access to a completed request. |
| `POST /drafts/{caseReference}/case-searches` | Accepts a UUID `searchId` and a case `reference`. The callback records `MATCHED`, `NO_MATCH` or `ERROR`. In `Draft`, repeating the same ID and normalised reference returns current status without another row or audit event. |
| `POST /drafts/{caseReference}/confirm-case-match` | Accepts `{"searchId":"20000000-0000-4000-8000-000000000000"}`. Runs `confirm-case-match` to bind the source from the latest recorded match and move the draft to `AwaitingPayment`. Repeating the confirmed search ID in that state returns the current status. |
| `POST /drafts/{caseReference}/cancel` | Takes an empty body. Runs `cancel-request` to move an eligible draft or awaiting-payment request to terminal `Cancelled`. Repeating cancellation returns the saved result. |

All four operations return `200` with `caseReference`, `state`, nullable bound `sourceCase`,
`paymentStatus` and `latestSearch`, and the booleans `canCancel` and `canStartPayment`.
`latestSearch` contains `searchId`, `outcome` and a nullable `sourceCase`. CCD keeps the full search
history and reference digests for the system-update role. It exposes a separate latest-result field to the
requester. The callback clears the raw search input before saving the case.
A request with pending
payment intent, an in-progress attempt or verified payment blocks both actions. A confirmed
failed attempt allows both actions again once no new intent is pending. Both flags are false
in terminal states. `Cancelled` has a limited requester read grant so an interrupted cancellation
can be recovered. `Completed` has no requester case or document grant.

The frontend uses this status to keep **Check your answers** read-only after preparation and clears
its active draft only once cancellation is confirmed. The next valid search creates a fresh
draft. An unknown or foreign reference returns `404 REQUEST_NOT_FOUND`. A changed result for
the same search ID, a stale confirmation or a blocked transition returns `409 REQUEST_CONFLICT`.
If CCD cannot confirm the update, the API returns `502 REQUEST_UPDATE_UNCONFIRMED`. The frontend
retains an unconfirmed search request and retries the same ID and reference before another lookup.
The frontend serialises draft creation within the journey and stops on an ambiguous creation or
grant outcome. Automatic creation retry is safe only for a definitive `503 WORKFLOW_UNAVAILABLE`.

The draft API requires both requester IDAM and the configured frontend S2S identity. CCD callbacks
require the acting IDAM identity and `ccd_data`. [HTTP authentication](configuration.md#http-authentication)

## Payment and completion

| Event | State transition | Data recorded |
| --- | --- | --- |
| `create-draft` | Creates `Draft` | Starts the request before the first valid lookup. |
| `record-case-search` | Remains in `Draft` | Runs as the requester. The callback appends a trusted match, miss or error and its recording time. |
| `confirm-case-match` | `Draft` → `AwaitingPayment` | Requires and stores the reference and source from the successful lookup. The payment service request reference, attempt reference and status start unset. |
| `cancel-request` | `Draft` or `AwaitingPayment` → `Cancelled` | Preserves saved source and payment data. The callback checks for unresolved or successful payment before allowing the transition. |
| `request-payment` | Remains in `AwaitingPayment` | Records the requester's start or retry intent in `paymentRequested`. The callback rejects this while an attempt is in progress or payment has succeeded. |
| `record-payment-service-request` | Remains in `AwaitingPayment` | Saves `paymentServiceRequestReference` from Payments. Repeating the event with the same reference is safe. CCD rejects a replacement reference. |
| `record-payment-attempt` | Remains in `AwaitingPayment` | Requires the saved service request, appends an `inProgress` row for a new payment reference and clears the pending payment intent. Repeating the event for the in-progress attempt is safe. |
| `record-payment-failure` | Remains in `AwaitingPayment` | Updates the matching current attempt to a confirmed `declined`, `timedOut`, `cancelled` or `error`. |
| `record-payment-success` | Remains in `AwaitingPayment` | Updates the matching current attempt to `success` after verification. Repeating the confirmation for that reference is safe. |
| `send-notification` | `AwaitingPayment` → `Completed` | Requires the saved source pair, verified payment, a stored copy ready for the requester and the accepted send. Saves the CCD Document and copy-link email record. |

A draft leaves its bound `sourceCase` unset until confirmation. CCD copies the matched reference
and source from the latest saved search when it confirms that search ID. The reference is text so
leading zeroes are preserved. The source uses `CCD_DIVORCE`, `CCD_NFD` or `FAMILYMAN`. Payment and
notification preserve the saved pair so every retrieval attempt targets the same source record.

CCD History records the requester on `confirm-case-match` when the callback binds the confirmed match.
The future source-system lookup will use the system user while the CCD event continues to run
as the requester. In the payment and completion flow, the backend reuses the saved service request
and supplies the provider's attempt reference to CCD. The system-update role grants access to
these events, the provider references and the attempt history.

The Java `PaymentData` model groups payment intent, references, status and history. CCD stores
these fields at the top level of the case data. Active-draft discovery projects
`data.paymentStatus` and `data.paymentRequested` for payment progress.

`paymentAttempts` holds one row per recorded attempt. Each row stores the provider reference, status and the UTC times when DA Search first recorded the row and last changed its status. Replaying the same event preserves the row and its timestamps. The case-level `paymentReference` and `paymentStatus` continue to show the current attempt for existing readers.

Keep the current reference and `inProgress` status if a payment status lookup times out. Record `timedOut` only when the provider confirms that the payment attempt itself timed out. After a confirmed failure, reuse the service request and start another attempt with a new payment reference.

The backend checks that the provider confirms successful payment for the recorded attempt before
calling `record-payment-success`. Wait for CCD to save `success` before retrieving the copy. The
backend stores the copy for this request and submits `send-notification` after Notify accepts
the copy-link email for sending. It submits the stored CCD Document and an email record with
the address from the creator's account and the acceptance time. The callback records that
acceptance and completes the case. The system-update user can write the send record and the
superuser can read it. The requester keeps access through the secure delivery link
once `Completed`.

If retrieval or notification is pending, the case remains in `AwaitingPayment` with
`paymentStatus=success`. Resume from the saved payment instead of starting a new one. The
live lookup, payment, document and delivery integrations still need wiring before production use.
