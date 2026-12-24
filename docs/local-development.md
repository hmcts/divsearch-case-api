# Local development

Run commands from the `divsearch-case-api` repo root. Use JDK 25 and access to HMCTS Azure Artifacts. The default CFTLib stack also needs `lsof` on `PATH`, a running Docker engine with Compose V2 and access to its images.

## Run the standalone API

For a local health check, start the API with its application defaults. Use CFTLib to exercise outbound S2S, the system-update user’s IDAM authentication and CCD with the local simulators and fixture credentials.

```sh
./gradlew bootJar
java -jar build/libs/divsearch-case-api.jar
```

In another terminal, run `curl -fsS http://localhost:4013/health`. Expect a response with `"status":"UP"`. Use [CFTLib](#run-with-centralised-ccd) to exercise the event through CCD.

## View or export the OpenAPI contract

With the API running on port `4013`, open [Swagger UI](http://localhost:4013/swagger-ui.html) or read the [OpenAPI JSON](http://localhost:4013/v3/api-docs). The documentation routes can be opened without credentials. Calling `POST /drafts` or a CCD callback from Swagger UI requires both an IDAM bearer token and an approved `ServiceAuthorization` token.

Generate a local copy of the contract without starting CFTLib:

```sh
./gradlew test --tests '*SwaggerPublisherTest'
```

The test verifies the draft and callback routes and writes the JSON to `build/openapi/divsearch-case-api.json`.

## Run with centralised CCD

```sh
./gradlew bootWithCCD
```

CFTLib generates and imports the case definition during startup. Open the casework UI at `http://localhost:3000` and use the local simulator password `password`.

1. Sign in as the local system-update user, `divsearch-workflow@example.com`. Choose **Create case**, select **Family Divorce**, **DA Search** and **Create DA Search request**, and submit with **Callback marker** blank. This exercises the creation callback as the backend.
2. Sign in as the local superuser, `divsearch-caseworker@example.com`, and open the saved case by its reference. Check that **Case details** shows `callback-executed` and **History** shows the creation event. This user can review the case without editing it.
3. To run the requester route, get a local IDAM token for `divsearch-requester@example.com` and send an empty `POST /drafts` to `http://localhost:4013` with that bearer token and `ServiceAuthorization` for the local `divsearch_frontend` service. Lease its simulated token with a JSON `POST` to `http://localhost:8489/lease` using `{"microservice":"divsearch_frontend"}`. Expect `201` and a `caseReference` from `/drafts`. CFTLib supplies the synthetic system-update credentials. The automated test exercises the same route and checks the CCD grant. [CFTLib tests](testing.md#draft-creation-and-access)

### Sign in from the DA Search frontend

Point the local frontend at the CFTLib API and IDAM simulator. Start the frontend sign-in flow and choose **DA Search citizen** on the simulator page, or enter `divsearch-citizen@example.com` with password `password`. Submit a valid **Find case** form to create a draft before the lookup. Repeat the search on the same draft, or use sign-out to end the session. The fixture has only the IDAM `citizen` role. The API assigns `[CREATOR]` on the newly created case as part of `POST /drafts`.

Search for `1738-6691-1718-6360` or `12345678901234` to match a synthetic case. The CFTLib-only reference `99999999999999` produces a lookup error. CCD records the signed-in citizen as the actor.

## Simulate payment and notification

With `bootWithCCD` running, the frontend server can send an empty
`POST /drafts/{caseReference}/simulate-payment-success` using the requester's IDAM bearer token and the frontend's `ServiceAuthorization`. The API
checks the requester's case-scoped `[CREATOR]` assignment in CCD. Confirm a matched case into
`AwaitingPayment` first.
The route exists only in the CFTLib source set.

The simulator records payment intent as the requester and records the synthetic service request,
attempt and verified result as the system-update user. It stores a sample copy in local CDAM and
records a simulated accepted send. It returns `200` with `caseReference` and `state: Completed`
after CCD confirms completion. It makes no live payment or email calls.

Repeat the same request as the same requester after an unconfirmed response. The simulator checks
the saved CCD events using stable references and acknowledges the same completion. Hidden cases
and other requesters' cases return `404 REQUEST_NOT_FOUND`. A visible but ineligible request returns
`409 REQUEST_CONFLICT`, and unconfirmed progress returns `502 REQUEST_UPDATE_UNCONFIRMED`.
Ordinary requester reads are denied in `Completed`.

## Troubleshoot startup

- `bootWithCCD` and `cftlibTest` check the ports their stack needs, including any configured CFTLib port overrides. If a port is occupied, Gradle reports the listener's name and PID or its container and Compose project. For example, `lsof -nP -iTCP:4452 -sTCP:LISTEN` shows local processes using CCD Data Store's port.
- Stop a standalone API, standalone CCD or a session from another checkout through its original launcher if you want to free its ports. The only automatic handover is from a verified `bootWithCCD` in this checkout to [`cftlibTest`](testing.md#run-the-checks).
- Each checkout has its own Compose project. Containers left running by an earlier session should be stopped through that session's original launcher. The occupied-port diagnostic helps identify them.
- If definition import or callbacks fail, inspect the service logs under `build/cftlib/logs/`. Check the generated callback URL against the API's listening address. [Configuration](configuration.md)

## Build the container and render the Helm chart

```sh
./gradlew bootJar
docker build -t divsearch-case-api:local .
docker run --rm -p 127.0.0.1:4013:4013 divsearch-case-api:local
```

Use the same standalone health check on port `4013`. Stop any other DA Search instance before binding that port.

From the repo root, use Helm to download the chart dependency and render with the local image name. The render writes Kubernetes manifests to stdout.

```sh
helm dependency build charts/divsearch-case-api
helm lint charts/divsearch-case-api
helm template divsearch-case-api charts/divsearch-case-api \
  --set java.image=divsearch-case-api:local
```

See [Build and deployment](deployment.md) for Jenkins and the settings used for deployed environments.
