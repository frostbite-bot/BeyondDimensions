# Logistics registration and jobs: design checkpoint (not a public API)

An addon should only need two ordinary hooks to participate: register a named adapter for an
endpoint it understands, and submit a request with a concrete resource, count and destination.
Most addons should not implement a scheduler, persistence format, undo or two-phase commit.

## Three identities, not a single key

1. **Resource identity** comes from the storage layer. The logistics layer carries an exact,
   immutable key and a positive long amount without requiring every addon to subclass an item
   stack. Matchers and recipe alternatives are resolved to concrete variants before custody.
2. **Address** is an addon-defined locator with a namespaced provider ID and a provider-owned,
   versioned payload. A face belongs to the address. A dimension and position are good Minecraft
   locators, not proof that the same machine or underlying storage still exists. Registration
   is by provider ID; collision is an error, not last-writer-wins. Public key/codec mechanics
   should follow the storage design once it is agreed; no dependency on an example key class.
3. **Resolved port** is short-lived and directional. Resolution includes the actor/network access
   context and must distinguish unavailable/unloaded, denied, gone and available. Resolving an
   unloaded chunk should not load it. A port may reveal the accounting owner so two differently
   addressed faces that use the same inventory are not counted twice or routed to themselves.
   An unknown owner is not evidence of two independent stores; do not offer aggregate stock or
   same-store loop guarantees without that capability. The adapter may assert a durable owner
   identity if it genuinely has one. Generic Minecraft capabilities normally cannot.

An address is safe to persist; an object, capability handle or token tied to the current session
is not. At dispatch time recheck the direction, access, and identity; check again following
invalidation or a reload. A provider absent after a pack update parks jobs and retains typed
cargo or its opaque serialized payload rather than reinterpreting or deleting it.

## One owner and one receipt per move

| Job boundary | What it means | If progress is impossible |
| --- | --- | --- |
| Requested | Specifies demand; owns nothing; simulated supply is not a reservation. | Wait or cancel without touching inventory. |
| Acquired | A particular owner gave up specific quantities, now held by the persisted job/host. | Retry the **same** authorized destination under a work budget. |
| Partially accepted | The recipient returned an actual accepted count. Subtract exactly that count. | Keep the remainder; never attempt to recall a completed foreign write. |
| Completed | No held goods remain and all lines were delivered. | Do not repeat delivery on ordinary resume. |
| Recovering | Target lost its incarnation, access was revoked, or the user canceled. | Use a permitted local recovery path. Full recovery inventory keeps the rest held, visibly blocked. |
| Indeterminate | The foreign implementation mutated then threw, or the process died between foreign mutation and journaling. | Do not blindly replay or issue a refund. Exactly-once requires stronger support from the sink or reconciliation by the owner. |

A budget charges attempts, not only successes. Persist progress/fairness when that matters to a
long-lived task; zero-acceptance at a full port must not create a busy loop. Reconcile after a
consistent normal save/load; do **not** claim crash atomicity across independently saved chunks.
An acknowledgment from a machine input is not an acknowledgment of recipe completion. A cooking
job needs an explicit completion signal/output claim of its own, including concrete remainders
and byproducts. Output collection from an ambiguous machine should never be promised by default.

## What stays optional

* External item/fluid/energy capabilities can participate as ordinary receipt-based ports.
  Co-owned transactional endpoints may add acquire-all/commit support. Same-tick simulation
  plus compensation is not enough for a third party's input-only machine.
* Exposing precise stable ownership, durable identity or idempotent destination receipts is an
  advanced addon feature, not mandatory boilerplate for every port. Lacking a guarantee
  changes a job's policy (wait/recover/refuse), not the value of its resource key.
* Simple registration should not require enumerating every resource. Enumeration and fuzzy
  matching are distinct capabilities. Route policy may choose another address **before**
  acquiring a target-bound kit, never behind the player's back afterward.
* A graph node invokes jobs; it does not make a foreign handler transactional. A general
  craft planner may produce a resolved multiset, but a scheduler still has to acquire actual
  inputs and respect output capacity, seed capital, cancellations and permissions.

## Acceptance probes before freezing names or serialization

Two different mod key families with identical display labels coexist. Duplicate provider IDs fail
deterministically. Two addresses resolving to one owner must not double stock. An unloaded or
denied target causes no extraction. Partial receipt then cancellation returns only the remaining
amount. Rebinding the same position to a different owner never sends a tail. A volatile owner
on restart must recover/ask, not infer identity. A full recovery buffer must retain the balance.
Malformed receipts or an uncertain write do not automatically retry. The small package-private
test model in `resourceflow-automation/src/test/java` exercises these policies; it intentionally
is not exposed as a frozen library API, network payload or saved data schema.
