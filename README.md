# DA Search Case API

Spring Boot case API for `DIV_SEARCH` in the `DIVORCE` jurisdiction. Centralised CCD Data Store owns the case data. A copy request progresses from `Draft` to `AwaitingPayment` to `Completed` after verified payment, successful document retrieval and confirmation that the copy-link notification was accepted.
An eligible request can also end in `Cancelled` before payment is confirmed.

## Get started

Use JDK 25 and access to HMCTS Azure Artifacts. Start Docker with Compose V2 to run the local CFT stack.

```sh
./gradlew generateCCDConfig bootJar
./gradlew cftlibTest
```

For the local casework UI, run `./gradlew bootWithCCD` and follow the [local walkthrough](docs/local-development.md#run-with-centralised-ccd).

## Guides

- [Contributing](CONTRIBUTING.md) covers opening and updating pull requests.
- [Architecture](docs/architecture.md) explains how the callback and centralised CCD fit together.
- [Configuration](docs/configuration.md) lists the local settings and defaults.
- [Local development](docs/local-development.md) covers standalone and casework UI runs.
- [CCD definitions and events](docs/contributing/changing-a-ccd-event.md) covers editing and generating definitions.
- [Testing](docs/testing.md) covers the CFTLib callback test and the deployed API checks.
- [Build and deployment](docs/deployment.md) covers the Jenkins pipelines, Helm chart and CCD import.

See the [documentation index](docs/README.md) for the full guide list.
