---
name: divsearch-review-change
description: Independently review substantive DA Search Case API changes before handoff using the request, clarifications and scoped change evidence.
---

# Review a DA Search change

Use this skill for substantive changes to API behaviour, CCD definitions or callbacks, case
access, persistence or test expectations.

## Request the review

Ask an independent subagent to review read-only. Provide the repository path, original user
request, later clarifications, final diff scoped to the task, contents of relevant new files and
verification results. If the checkout has no commit baseline, list the exact changed files and
provide any available before-and-after files or outputs. Identify any missing baseline evidence.
Flag assumptions separately and let the reviewer form its own assessment before sharing yours.

## Review the change

- Does each changed rule have one authoritative owner?
- Do callers receive only the data and operations they need?
- Do tests cover the rule where it lives and verify the affected journey, including CCD read-back when persistence or permissions change?
- Compare the implementation with the request and clarifications. Flag unmet requirements,
  unintended behaviour changes and assumptions that need confirmation.
- Look for duplicate rules, unnecessary indirection and existing code that can be reused while
  preserving behaviour for current callers.
- Trace untrusted inputs through the API, CCD callbacks and service calls. Where relevant, check
  requester IDAM and calling-service S2S authorisation, case ownership, CCD event and field grants,
  and exposure of personal data or secrets in logs and responses.
- Consider compatibility with stored cases, boundary values, retries, concurrency and failures
  after a partial write. Check that tests exercise relevant failures and assert the saved state.
- Assess whether the verification covers the affected behaviour. Where relevant, check regular
  and preview definitions, callback routing, and CFTLib or CCD read-back evidence for case access,
  state transitions and saved data. Use the
  [primitives catalog](../../../docs/primitives.yaml) and [testing guide](../../../docs/testing.md).
- Report actionable findings in priority order with file and line, the impact, and a proportionate
  fix or verification step. State whether there are any findings and list verification gaps.

## Close the review

Address confirmed findings and rerun the affected checks. Ask the reviewer to reassess material
changes made after review. Report any unresolved findings or verification gaps at handoff.
