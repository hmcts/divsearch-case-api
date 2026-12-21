# DA Search Case API

Spring Boot service and Java CCD definitions for `DIV_SEARCH` in the shared `DIVORCE` jurisdiction. Centralised CCD owns the case data. The SDK routes event callbacks to DA Search.

## Where to start

- [README](README.md) for setup and guide links.
- [Architecture](docs/architecture.md) for the callback flow and source layout.
- [Making a change](docs/contributing/README.md) for definition and test guidance.
- [Contributing](CONTRIBUTING.md) for pull request guidance.

## Working in this repo

- Use the [primitives catalog](docs/primitives.yaml) to find the code, tests and guides for a capability. Record durable decisions using the [ADR template](docs/decisions/0000-template.md).
- Edit definitions in the Java CCD configuration. Generate JSON with `./gradlew generateCCDConfig` and treat the files under `build/` as build output.
- Use synthetic users and case data in the local CFTLib source sets.
- Use the Gradle wrapper. After Java changes, run `./gradlew spotlessApply` and `./gradlew check`. For definition or callback changes, also run `./gradlew generateCCDConfig cftlibTest` and confirm the case read-back from centralised CCD.
- For changes to behaviour, validation, authorisation or tests of those rules, run focused PIT on the classes that own the affected behaviour, including classes that share the rule. Run app-wide PIT only when explicitly requested. [Mutation testing](docs/testing.md#run-mutation-testing)
- For documentation-only changes, run `./gradlew checkDocs`.
- When opening or updating a pull request, keep the template headings and complete the applicable sections. Carry forward details from the existing description that still apply. [Pull request template](.github/PULL_REQUEST_TEMPLATE.md)
- For chart or pipeline changes, verify the Helm render and the deployed Gradle tasks described in [Build and deployment](docs/deployment.md). Use a definition artifact whose callback URL matches the deployment that will receive CCD requests.
- Before handing back a substantive change, ask an independent subagent for a read-only review of the original request, later clarifications, the scoped final diff and any new files. Address confirmed findings and follow the [DA Search review skill](.agents/skills/divsearch-review-change/SKILL.md) to verify and close the review.
