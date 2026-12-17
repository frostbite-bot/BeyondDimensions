# Server-side transfer jobs (experimental)

The automation JAR's logistics package can move one exact, opaque family/key between two real
ports without depending on Minecraft, a resource family, or BeyondDimensions. This is a usable
preview, not a stable API, network protocol or save format. It is distinct from the Network
Interface kit which dispatches marked stock to one block face. It is not a recipe planner.

## Publish something the server already knows is loaded

On the server thread the host registers a namespaced provider and gives that addon the returned
publisher. On load, the addon publishes its live port and authorization checks. Close that lease
on unload or when the port/owner changes. Lookup only searches these entries; it never loads a
chunk or calls a world resolver. A read callback is not a permission token.

A location/face locates a port, not its backing stock. Two mods wrapping the same storage must
supply the same authoritative accounting owner. If the host cannot establish distinct owners, it
refuses the transfer. Default bindings last one load/session. Only a trusted publisher that can
prove owner, protocol and inventory incarnation across a reload should use a durable binding;
replacing the store at the same position must change its incarnation. Clients cannot set these
when requesting transfers. These are contracts between code in one trusted JVM, not protection
from malicious mods. Requests, actors and saved balances come from the trusted host.

## Move and account for one line

Create a job with a resource envelope, source, destination, recovery address and positive total.
The host advances it within its server tick budget. Each call attempts at most one mutating
operation. It does not spin while blocked, and records what was actually accepted rather than
what simulation predicted. The host owns and persists the job; the job never enumerates another
inventory or spends the same goods while they are in custody.

- Before withdrawal it checks source withdrawal, destination delivery and recovery permission,
  plus distinct source/destination owners and possible capacity. A partial real withdrawal is valid.
- It rechecks both ends on delivery. An unloaded endpoint waits; loss of a provider, revoked
  permission, changed owner/protocol/incarnation, or cancellation takes held goods to recovery
  instead of a different destination. Recovery checks its own permission and identity. A full
  recovery store does not destroy the remaining cargo. If recovery identity cannot be established
  after reload, the host must reconcile it; this version does not silently assign a new owner.
- If the resource family/schema is unavailable, its opaque envelope stays intact. No automatic
  withdrawal, delivery or refund is possible until that resource is understood again.
- A truthful positive receipt increments delivered/returned. If an external mutation throws or
  gives an impossible receipt, even after making a partial change, its affected upper bound moves
  to **in doubt**, not available cargo. On restore, advance and cancel this quantity cannot be
  resent, returned or exposed as stock. It requires human/provider reconciliation. No automatic
  guess can tell how much of a throwing call actually succeeded.

Snapshots support ordinary saves and byte reconstruction. They do **not** make foreign inventory
and job storage a single crash-safe transaction. Power loss between foreign mutation and saving
the job can still lose or duplicate resources; a future integration needs durable write-ahead
attempts, idempotent receipts or a genuinely shared transaction before making stronger guarantees.
No field in a client-provided snapshot or in a client-declared actor is trusted.

## Acceptance

Run `:resourceflow-automation:verifyProviderJobs` or `:resourceflow-automation:check`. The
fixture uses separately named addon families with equal bytes, two adapters over one stock,
denied, full and unloaded ports, live replacement, staged partial delivery, and recovery under
backpressure. It serializes/copies/restores the snapshot (including unknown cargo), and exercises
an endpoint that actually receives part of a transfer and then throws. This is a server API
test, not evidence that every external mod's port honors the contracts, nor a server-kill test.
