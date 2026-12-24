## What changed?

Describe the change and its impact on users or operations.

## Assumptions and decisions for review

Explain any assumptions or decisions the requirements left open, why you made them and what
you want reviewers to confirm.

## Primitives affected

List the affected primitive IDs and describe what changed for each. [Primitives catalog](../docs/primitives.yaml)

## Compatibility and rollout

Describe any impact on callers, existing cases, saved data or in-flight requests. For changes
that affect a centralised CCD definition import, say whether they apply to `DIV_SEARCH`, the PR
preview case type `DIV_SEARCH-<PR number>`, or both. Include any callback URL changes, the required
deployment and import order, and how to recover if rollout fails. [High Level Data Setup](../docs/deployment.md#high-level-data-setup)

## How was it verified?

List the checks you ran and their results. Where relevant, describe what you verified through
CFTLib or the local casework UI and which case types you exercised. Record any checks you could not run and why.
For application code changes, record the changed-line coverage result and explain any shortfall.
[Testing guide](../docs/testing.md) · [Changed-line coverage](../docs/testing.md#changed-line-coverage)
