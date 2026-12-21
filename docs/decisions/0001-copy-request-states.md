# 0001 Track payment separately from copy-request submission

**Status:** Accepted

## Context

A DA Search case represents a request for a copy of an existing order. Payment can succeed before the copy is available. A requester must be able to resume retrieval without paying again.

## Decision

Follow the NFD-style state sequence `Draft` → `AwaitingPayment` → `Completed`. Persist the Payments service request reference once and reuse it across attempts. Record each attempt and its outcome using the six NFD payment status IDs, and expose the current attempt through the case-level payment reference and status. Leave the status unset until there is an attempt. Record `Completed` when a verified `success` is already saved and the system-update user records a stored copy ready for download and an accepted copy-link notification.

Allow a requester to end a `Draft` or `AwaitingPayment` request in terminal `Cancelled` through the
Case API. Block the transition while payment intent is pending, an attempt is unresolved or
payment has succeeded. Keep the case and its history when the requester starts again.

## Consequences

After payment, a failed retrieval leaves a paid request available for retry. The backend uses the saved payment record when it resumes retrieval. Notification delivery can retry independently before completion. The system-update role needs access to the payment and notification events. Check the Common States Model deviation through the applicable governance process before shared rollout.

See [the payment and completion flow](../architecture.md#payment-and-completion) and [its tests](../testing.md#payment-and-completion).
