# DA Search architecture decision records

Use the [template](0000-template.md) for durable choices about case ownership, event callbacks, or deployment. Choose the next available number and add the record to this index. Link it from each affected primitive in the [catalog](../primitives.yaml).

When a later ADR replaces a decision, keep both records. Update the earlier status to **Superseded by** and link the higher-numbered ADR using its four-digit number as the link text.

- [0001 Track payment separately from copy-request submission](0001-copy-request-states.md)
