# Change a CCD definition or event

The `ccd/model` package defines case data, states and roles. Define each event as a Spring-managed `CCDConfig`. Put requester events granted to `[CREATOR]` in `citizen.event` and backend events run by the system-update identity in `systemupdate.event`. `CreateDraft` registers `create-draft` with its event grants and the `initialiseDraft` about-to-submit callback. Case-wide settings live in `DivSearchCcdConfiguration`. [Case model](../../src/main/java/uk/gov/hmcts/reform/divsearch/ccd/model/), [Creation event](../../src/main/java/uk/gov/hmcts/reform/divsearch/systemupdate/event/CreateDraft.java), [Case configuration](../../src/main/java/uk/gov/hmcts/reform/divsearch/ccd/DivSearchCcdConfiguration.java)

Edit the Java configuration and regenerate the JSON. Review callback input validation, state transitions and access grants together. Declare field grants on the CCD model. The same role needs the relevant case type, event, state and field access for the create-and-read test. Keep the four search and work-basket input and result layouts populated so the Definition Store can import the case type.

DA Search events run through the API and validate required inputs at the API or callback boundary. Add a `CaseEventToFields` placement only when CCD needs it at runtime. The workbook template keeps the sheet even when DA Search supplies no rows.

The SDK supplies the `caseHistory` field. `CaseHistoryFieldGrant` declares read access for the superuser and system-update roles that see the History tab. [History field grant](../../src/main/java/uk/gov/hmcts/reform/divsearch/ccd/CaseHistoryFieldGrant.java)

## Naming conventions

Use these rules when adding or changing DA Search CCD definitions.

| Item | Convention | Example |
| --- | --- | --- |
| Jurisdiction ID | Use uppercase letters with underscores between words. DA Search uses the shared Divorce jurisdiction. | `DIVORCE` |
| Case type ID | Use uppercase letters with underscores between words for the base ID. Append `-<PR number>` in preview. | `DIV_SEARCH`, `DIV_SEARCH-47` |
| Event ID | Use lowercase kebab-case. Use PascalCase for the Java class name. | `create-draft` in `CreateDraft` |
| State ID | Use PascalCase. | `AwaitingPayment` |
| Field and page IDs | Use lower camel case. | `callbackMarker` |
| CCD sheets | Use the canonical CCD worksheet names and preserve their spelling and capitalisation. | `CaseType`, `CaseEvent`, `CaseField`, `AuthorisationCaseEvent` |
| Import workbook | Name each file `ccd-<case-type>-<environment>.xlsx`. See [workbook packaging](../deployment.md#package-a-workbook-locally). | `ccd-DIV_SEARCH-aat.xlsx`, `ccd-DIV_SEARCH-47-preview.xlsx` |

Before renaming an event already in a shared environment, check the imported definition and its callers. Coordinate the definition and backend rollout so CCD calls a callback that the running API can handle.

## Generate and inspect the definition

```sh
./gradlew generateCCDConfig
```

Review these files under `build/ccd-definition/DIV_SEARCH`.

| File | Expected content |
| --- | --- |
| `Jurisdiction.json` | `DIVORCE` with the shared **Family Divorce** name. |
| `CaseType.json` | `DIV_SEARCH` belongs to `DIVORCE`. |
| `CaseEvent/create-draft.json` | State `Draft` and `CallBackURLAboutToSubmitEvent` set to `http://localhost:4013/callbacks/about-to-submit?eventId=create-draft` with the default settings. |
| `CaseEvent/record-case-search.json` | Accepts a `caseSearchRequest` from `[CREATOR]`. The callback runs the synthetic lookup, appends the result to `caseSearches`, updates the requester-visible latest result and clears the input. |
| `CaseEvent/confirm-case-match.json` | Requires the latest matched search ID, binds its source and moves `Draft` to `AwaitingPayment`. |
| `CaseEvent` | `record-payment-service-request`, `record-payment-attempt`, `record-payment-failure` and `record-payment-success` each have their own callback URL and keep the case in `AwaitingPayment`. |
| `CaseEvent/cancel-request.json` | Allows `[CREATOR]` to move `Draft` or `AwaitingPayment` to `Cancelled` once there is no unresolved or successful payment. |
| `CaseEvent/send-notification.json` | Transitions from `AwaitingPayment` to `Completed`. The callback requires the saved source case, verified payment, a ready copy and an accepted send record. |
| `CaseField.json` | `paymentServiceRequestReference` and `paymentReference` are separate text fields. `paymentAttempts` is a collection of `PaymentAttempt` rows. `sourceCase` uses `SourceCase`, `copyLinkEmail` uses `CopyLinkEmail` and `copyDocument` is a CCD Document. |
| `ComplexTypes` | `PaymentAttempt` has a text reference, the `PaymentStatus` fixed list and `createdAt` and `lastUpdatedAt` DateTime fields. `SourceCase.reference` is Text and `SourceCase.source` uses the `Source` fixed list. `CopyLinkEmail.sentTo` is Email and `CopyLinkEmail.sentAt` is DateTime. |
| `FixedLists/CaseSearchOutcome.json` | The outcome IDs `MATCHED`, `NO_MATCH` and `ERROR`. Only `MATCHED` requires a source. |
| `FixedLists/Source.json` | The source IDs `CCD_DIVORCE`, `CCD_NFD` and `FAMILYMAN`. |
| `FixedLists/PaymentStatus.json` | The NFD payment status IDs `inProgress`, `success`, `declined`, `timedOut`, `cancelled` and `error`. |
| `CaseRoles.json` and `RoleToAccessProfiles.json` | `[CREATOR]` is a case role that maps to its matching access profile. State grants control when that profile can access the case. The two legacy IDAM mappings cover the superuser and system-update roles. |
| `AuthorisationCaseType.json` and `AuthorisationCaseState.json` | `[CREATOR]` has `RU` at case type and in `Draft` and `AwaitingPayment`. The extra case-type row comes from `CreatorCaseTypeGrant` because the SDK skips bracketed roles. |
| `AuthorisationCaseEvent` and `AuthorisationCaseField` | The system-update user creates drafts and runs provider and notification events. `[CREATOR]` runs search, confirmation, payment intent and cancellation in the allowed states. Internal search and payment histories, provider references and the document remain outside requester field grants. Superuser event read grants support history. |

The **Request progress** tab shows the payment request flag and payment status. The requester confirms the match on **Check your answers** and the callback copies the trusted source on `confirm-case-match`.

Keep the generated files in `build/`. CFTLib generates and imports its own copy into the local Definition Store at startup. Run [`cftlibTest`](../testing.md) to verify that CCD executes the callback and saves the returned data.

For preview-only changes, render with a numeric `DIVSEARCH_CASE_TYPE_SUFFIX` and confirm the generated directory and event case type both carry that suffix. See [High Level Data Setup](../deployment.md#high-level-data-setup) for how Jenkins imports the result.
