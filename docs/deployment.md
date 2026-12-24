# Build and deployment

The DA Search API follows the CFT common pipeline under product `divsearch` and component `case-api`. It deploys as one Java service and imports definitions into centralised CCD.

## Jenkins pipelines

| File | What it runs |
| --- | --- |
| [`Jenkinsfile_CNP`](../Jenkinsfile_CNP) | Builds the JAR and image, runs Gradle `check` including CFTLib, deploys with Helm, runs High Level Data Setup for approved environments, and runs the deployed API checks. The build agent needs Docker Compose V2 and access to the CFTLib images. |
| [`Jenkinsfile_nightly`](../Jenkinsfile_nightly) | Runs the centralised CCD callback test with CFTLib after the build. The agent needs Docker with Compose V2 and access to the CFTLib images. |

DA Search uses the `divsearch` namespace and the No Fault Divorce team settings. Map product `divsearch` to the `divsearch` namespace in the CFT team config. Register `hmcts/divsearch-case-api` in the CFT deployment controls and environment approvals and assign the `jenkins-cft-d-i` topic. Use `master` for the common pipeline's post-merge stages. [CNP new-component guidance](https://hmcts.github.io/cloud-native-platform/new-component/)

Configure Flux to track the `divsearch-case-api` chart and promoted images from `hmctsprod.azurecr.io/divsearch/case-api` through its own image policy. Suspend the initial Helm release until the chart is published and the first `prod-*` image tag is available. Check that shared CCD can reach the stable ingress. Import the definition with the selected callback URL and set the frontend's Case API URL to the same service.

## Deploy the service chart

The [Helm chart](../charts/divsearch-case-api/Chart.yaml) wraps the HMCTS Java chart. The pipeline supplies the image and FQDN for preview and AAT. In a PR, the preview values pass Jenkins `CHANGE_ID` and the matching case type suffix to the Java pod and the callback URL from the same FQDN used by the ingress. The callback target is the deployed preview URL reported by Jenkins.

Regular environments use `DIV_SEARCH`. The pipeline generates definitions against the stable service endpoint in those environments, including when the AAT pipeline uses a temporary staging release for smoke tests. Set the target-specific URL override if the stable endpoint differs from the default in [Configuration](configuration.md#jenkins-import-settings). In every environment, the centralised CCD Data Store must be able to reach the selected callback URL.

The API pod needs network access to the target IDAM UserInfo endpoint and Service Auth Provider. CCD Data Store must forward the event actor's IDAM bearer token and its `ccd_data` S2S token. The API validates forwarded user tokens without a DA Search OAuth client secret. See [HTTP authentication](configuration.md#http-authentication) for the probe and scrape routes that can be called without tokens.

## High Level Data Setup

Jenkins checks environment approval after checkout, before enabling High Level Data Setup or requesting importer credentials. PR preview uses the shared AAT Definition Store and requires approval for both environments. On `master`, an approved AAT target enables the stage and production imports require independent production approval. The supported environment branches are `demo`, `perftest` and `ithc`, each using its target's approval.

For each enabled stage, Jenkins selects the callback URL and runs the Gradle `highLevelDataSetup` task. It generates and packages the definition, then uses BEFTA to register the `caseworker-divorce-superuser` and `caseworker-divorce-systemupdate` CCD access profiles and import the workbook. Any failed registration or import fails the step. The pipeline archives `build/ccd-import/<environment>/ccd-<case-type>-<environment>.xlsx`, using the same name as the importer.

The task launches `HighLevelDataSetupApp` from the `definitionImport` source set. BEFTA and its dependencies are scoped to the import task. The application and CFTLib use the same S2S client version as TEC. [Importer source](../src/definitionImport/java/uk/gov/hmcts/reform/divsearch/ccd/HighLevelDataSetupApp.java)

| Target | CCD Definition Store | Imported case type |
| --- | --- | --- |
| PR preview | Shared AAT | `DIV_SEARCH-<CHANGE_ID>` |
| AAT, production, demo, perftest, ithc | Target environment | `DIV_SEARCH` |

Provision an importer account with `ccd-import` access and place its `definition-importer-username` and `definition-importer-password` secrets in the appropriate `divsearch-<environment>` vault. The CFT pipeline supplies the target's CCD gateway OAuth and S2S credentials from the platform vaults. The preview uses the AAT product and platform vaults. The Jenkins environment agent must have access to read those secrets and reach IDAM, S2S and Definition Store, and must be able to run the definition processor image.

Use the IDAM role `caseworker-divorce-superuser` for read-only superuser access and `caseworker-divorce-systemupdate` for the backend identity that creates and progresses the request. The workbook maps these IDAM roles and the `[CREATOR]` case role to their corresponding CCD access profiles. The importer registers the two IDAM access profiles, and CCD reads `[CREATOR]` from the `CaseRoles` sheet.

Before importing into a shared environment, confirm that the DA Search system-update user has the role `caseworker-divorce-systemupdate` and review access for existing holders of that role. Depending on their effective CCD access, those identities can inherit DA Search system-update permissions, including read access to the copy-link send record. Review the DA Search identity's access to NFD and other case types that map the same role.

Before replacing a shared definition, check for scaffold cases in the old `Created` state and plan their migration to `Draft`. If a previous definition was used for payment or submission, check existing cases for the source pair and old text document IDs before rollout. Move any saved flat source values into `sourceCase.reference` and `sourceCase.source` so paid requests can still retrieve their copies.

Check whether any DA Search cases use the former `Submitted` state or have `submit-request`
in their History. If they do, agree how to preserve access and audit history before importing
the revised definition. The import leaves stored case states and audit entries as they were.

If a shared definition still contains `create-case`, coordinate the switch to `create-draft` and verify that CCD has removed the former superuser create access. Existing drafts or awaiting-payment cases need a verified `[CREATOR]` assignment before requesters can resume them. The state grants restrict requester access to `Draft` and `AwaitingPayment`.

If the current definition filters the `[CREATOR]` mapping by case access category, import the updated workbook before routing draft creation to the API version that omits the field. After import, check requester access on an existing draft and a completed case.

Coordinate the switch from the previous `citizen-*` event IDs and `prepare-payment` with callers that use those CCD events. Verify that CCD has the final event IDs and their callback URLs before accepting traffic. For existing unpaid requests that need a further attempt, recover and record the Payments service request reference before retrying.

For older cases with only a current attempt, the first accepted attempt or outcome update can record the known reference and status in the collection. Its timestamps record when the row was added. To recover earlier attempts or their original timestamps, use Payments or CCD event history before rollout.

### Draft creation and case assignment

Provision the `divsearch` OAuth client and system-update user. The account needs `caseworker-divorce-systemupdate` for the DA Search case definition and `caseworker-divorce` for CCD's case-access endpoint. Confirm that CCD can resolve the requester's IDAM user ID for creation audit attribution.

Provision the outbound `divsearch_case_api` S2S registration and permit it to call the target CCD Data Store. In the product vault, add `s2s-case-api-secret`, `idam-secret`, `idam-systemupdate-username` and `idam-systemupdate-password`, then enable the application's vault mount for that environment. CFTLib exercises this route with synthetic credentials and the locally authorised `ccd_gw` S2S identity. [Runtime settings](configuration.md#helm-and-environment-settings)

Enable the platform's `global.enableKeyVaults` setting so the API receives the real credentials. Startup can succeed with the synthetic fallback values, so a healthy rollout still needs a draft flow check against the environment's IDAM, Service Auth Provider and CCD.

Register `divsearch_frontend` in Service Auth Provider and provision its secret for server-side token generation before routing frontend traffic. The chart allows `ccd_data` and `divsearch_frontend`. If the registered frontend service name differs, set `DIVSEARCH_FRONTEND_S2S_SERVICE` and include that name in `S2S_AUTHORISED_SERVICES`. The frontend forwards its S2S token and the requester's IDAM bearer token to the draft API. CCD applies the case and event grants to that requester for reads, search, confirmation and cancellation.

For draft recovery, verify that the Case API's outbound S2S identity can call CCD Data Store
`POST /searchCases` and that CCD is indexing the target DA Search case type. Exercise recovery
with a real requester token after creating and assigning a draft. [Recovery contract](architecture.md#recover-an-active-request)

If `POST /drafts` reports pending requester access, use the reference from the DA Search service log to reconcile the grant against the creator in CCD's audit. A repeat create request can create another draft. Coordinate the frontend, API and CCD definition switch for both regular and preview case types. The frontend must send a reference to the search endpoint and the updated definition must grant the citizen events to `[CREATOR]`. Existing unconfirmed drafts need a fresh search to populate the requester-visible match. Previously bound cases keep their source and payment data. Earlier local testing found that removing an event kept its audit row in CCD while hiding it from the casework UI’s History tab. Check whether staff rely on entries for retired event IDs before replacing a shared definition. The payment and completion flow still needs to consume payment intent, call Payments and issue the secure delivery link. [Draft journey contract](architecture.md#prepare-or-cancel-a-request)

## Preview teardown

PR preview enables the [CCD cleanup chart](https://github.com/hmcts/chart-ccd-def-cleanup/tree/9.0.5). When Helm uninstalls the release, the chart sends the PR number and base ID `DIV_SEARCH` to the shared non-production CCD stores. The Definition Store targets `DIV_SEARCH-<CHANGE_ID>`. The Data Store cleanup targets test cases for that same suffixed type.

Jenkins uses its non-production environment, AAT by default, for both the preview import and the chart's cleanup targets. The cleanup job needs network access to the shared CCD testing-support endpoints. These endpoints must be enabled in the target non-production stores. Base and AAT deployment values keep cleanup disabled.

For manual testing after a PR build, retain the release with the `enable_keep_helm` label. Use Helm teardown for the retained release so its cleanup hook runs.

## Package a workbook locally

The workbook basename is `ccd-<case-type>-<environment>.xlsx`. Run `./gradlew packageCcdDefinition` without a target to produce `build/ccd-import/ccd-DIV_SEARCH-dev.xlsx`. Provide a target to reproduce a Jenkins workbook for inspection. Packaging runs locally and does not contact CCD.

```sh
DIVSEARCH_IMPORT_ENVIRONMENT=preview \
  DIVSEARCH_CASE_TYPE_SUFFIX=47 \
  DIVSEARCH_CALLBACK_URL=https://divsearch-case-api-pr-47.example.com \
  ./gradlew packageCcdDefinition
```

The example produces `build/ccd-import/preview/ccd-DIV_SEARCH-47-preview.xlsx`. Set the target to `aat`, leave the case type suffix unset, and supply the stable AAT service URL to produce `build/ccd-import/aat/ccd-DIV_SEARCH-aat.xlsx`. Review the callback URL and case type before any manual import.
