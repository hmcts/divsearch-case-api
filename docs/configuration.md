# Configuration

Application defaults are in [`application.yaml`](../src/main/resources/application.yaml). Local CFTLib task settings are in [`build.gradle`](../build.gradle).

| Setting | Default | Effect |
| --- | --- | --- |
| `SERVER_PORT` | `4013` | HTTP port for the case API. |
| `DIVSEARCH_CASE_TYPE_SUFFIX` | Empty | A numeric PR ID appends a suffix to `DIV_SEARCH`. Leave it empty for regular environments. |
| `DIVSEARCH_CALLBACK_URL` | `http://localhost:4013` | Base URL written into the generated CCD event definition. The SDK adds the callback path and event ID. |
| `DIVSEARCH_IDAM_URL` | `IDAM_API_URL` when set, otherwise `http://localhost:5062` | IDAM base URL for validating incoming bearer tokens through `/o/userinfo`. |
| `DIVSEARCH_S2S_URL` | `S2S_URL` when set, otherwise `http://localhost:8489` | Service Auth Provider used to validate API callers and lease the outbound draft client's S2S token. |
| `DIVSEARCH_CCD_DATA_STORE_URL` | `http://localhost:4452/data` | CCD Data Store base URL for draft creation and case-access grants. |
| `DIVSEARCH_S2S_MICROSERVICE` | `divsearch_case_api` | Outbound S2S identity that Data Store authorises. |
| `S2S_SECRET` | Synthetic Base32 secret | Sets `idam.s2s-auth.secret` for the outbound S2S lease. Supply the real service secret in shared environments. |
| `S2S_AUTHORISED_SERVICES` | `ccd_data` in standalone runs, `ccd_data,divsearch_frontend` in Helm and CFTLib | Comma-separated allowlist of approved inbound S2S service names. Keep `ccd_data` for callbacks. |
| `IDAM_CLIENT_ID` | `divsearch` | OAuth client used by DA Search to obtain the system-update user’s IDAM token. |
| `IDAM_CLIENT_SECRET` | `local-divsearch-client-secret` | Secret for the DA Search OAuth client. |
| `IDAM_SYSTEM_UPDATE_USERNAME` | `dummysystemupdate@example.test` | Sets `idam.systemupdate.username` for the system-update user. |
| `IDAM_SYSTEM_UPDATE_PASSWORD` | `dummy` | Sets `idam.systemupdate.password` for the system-update user. |
| `DIVSEARCH_CFTLIB_DEFINITIONS` | `build/cftlib/ccd-definition` | Absolute output path supplied by Gradle to the local definition configurer. |
| `DIVSEARCH_CFTLIB_DATA_STORE_URL` | `http://localhost:4452/data` | Data Store base URL used by the CFTLib test and the application running inside CFTLib. |
| `XUI_JURISDICTIONS` | `DIVORCE` | Jurisdiction configured by the Gradle CFTLib tasks for the local ExUI session. |

When changing the API host or port, set `DIVSEARCH_CALLBACK_URL` to a URL reachable from CCD and regenerate the definition. For example, `SERVER_PORT=5413` and `DIVSEARCH_CALLBACK_URL=http://localhost:5413` align the local listener and callback URL.

## HTTP authentication

Send `Authorization: Bearer <token>` from the target environment's IDAM and `ServiceAuthorization` with the approved calling service's token. DA Search checks the token with UserInfo and requires a user ID in the response. Missing or rejected user tokens receive `401`. A failure to reach IDAM receives `503`. The monitoring routes `/health`, `/health/liveness`, `/health/readiness` and `/prometheus` are exempt, as are the OpenAPI and Swagger UI routes. `/info` requires both IDAM and an allowlisted service token.

Missing or invalid service tokens receive `401`. Authenticated services outside the allowlist receive `403`. CCD callbacks accept only `ccd_data`. The draft API and CFTLib payment simulator explicitly require the service named by `DIVSEARCH_FRONTEND_S2S_SERVICE`, which defaults to `divsearch_frontend`. The frontend sends that S2S token alongside the requester’s IDAM bearer token. Application handlers without a calling-service requirement deny access. `S2S_AUTHORISED_SERVICES` must include the registered frontend service name before rollout. CFTLib uses simulated authentication and a local frontend identity. See [local development](local-development.md#run-with-centralised-ccd).

## Helm and environment settings

The Helm base values set port `4013`, enable Prometheus and derive the stable ingress, callback URL, IDAM, Data Store and Service Auth Provider URLs from `global.environment`. Jenkins supplies the built image and ingress host through the preview and AAT overlays. Preview uses the shared AAT services. Production uses `https://idam-api.platform.hmcts.net`. [Base values](../charts/divsearch-case-api/values.yaml), [Preview overlay](../charts/divsearch-case-api/values.preview.template.yaml), [AAT overlay](../charts/divsearch-case-api/values.aat.template.yaml)

The chart mounts secrets from the `divsearch-<environment>` vault when the platform sets `global.enableKeyVaults=true`. Configure the deployed service account identity and vault access. The image reads its optional Application Insights connection string from `/mnt/secrets/divsearch/app-insights-connection-string`, and Spring loads the draft client credentials from the same mount.

Base application defaults allow standalone startup and definition generation. Shared environments must supply real S2S credentials and system-update IDAM credentials through the existing vault aliases. When a requester starts a draft, DA Search authenticates the system-update user and leases its outbound S2S token. If the provider rejects either set of credentials, the endpoint returns `503 WORKFLOW_UNAVAILABLE`. The CFTLib tasks override the application defaults with credentials for their local simulators.

## Jenkins import settings

- The preview chart sets both `CHANGE_ID` and `DIVSEARCH_CASE_TYPE_SUFFIX` from the Jenkins PR number. It uses the ingress FQDN for `DIVSEARCH_CALLBACK_URL`. Jenkins uses that release URL to generate the imported definition.
- The preview cleanup dependency uses the same PR number and Jenkins non-production environment. Its `case_type_ids` list contains the base ID `DIV_SEARCH`. The CCD cleanup endpoints append the PR suffix.
- For a regular environment, Jenkins and the base chart use `http://divsearch-case-api-<environment>.service.core-compute-<environment>.internal`. If the stable hostname differs, update the Helm ingress and callback values and set the matching Jenkins override, such as `DIVSEARCH_CALLBACK_URL_AAT` or `DIVSEARCH_CALLBACK_URL_PROD`.
- Jenkins sets `DIVSEARCH_IMPORT_ENVIRONMENT` from the CFT stage context. Gradle uses it for the workbook basename and environment directory. Local packaging defaults the basename's environment to `dev`. The importer checks that the explicit target matches the argument supplied by the CFT pipeline.
- CFT's High Level Data Setup wrapper supplies `DEFINITION_STORE_URL_BASE`, `IDAM_API_URL_BASE`, `S2S_URL_BASE`, the importer credentials, and the CCD gateway OAuth and S2S configuration. These settings are scoped to the import job. The running API uses its own IDAM and Service Auth Provider URLs to validate forwarded tokens.

See [High Level Data Setup](deployment.md#high-level-data-setup) for approvals, vault names and the import flow.
