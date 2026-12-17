# An external provider, consumed by BD

The source under `src/` is the loader-independent business logic of an addon supplying three ports:
a source, sink and recovery buffer, and a resource family not built into BD. It compiles against
only the two ResourceFlow libraries, not BD or a Minecraft mod loader. In a real mod, its lifecycle
adapter would receive a server-scoped family registrar and publisher from the host, call it as
machines load and unregister leases on unload. A mod must not choose a namespace that the loader
has assigned to someone else. Merely installing or registering this addon does not start any route.

`NetworkFlowRequests.request` is BD's explicit, server-side consumer entry point. It uses a real
server player and DimensionsNet. Its conservative policy for this experimental slice is **online,
alive, not spectating, owner or manager of the live network** at creation and on each outgoing step.
External ports independently authorize the network + player principal and action. Revocation or
disconnect cancels unstarted work; held goods can return only via the separately granted original
recovery port. No client-supplied actor, tick driver, auto-discovery, command or UI is installed;
the server host owns scheduling, lifecycle and persistence.

The runnable fixture uses the real BD order controller with a controllable server-authority
predicate, not a Minecraft server or a packaged NeoForge mod. Compile all three artifacts separately
and exercise default no-route, refusal, distinct network principals, revocation/refund, delivery
and unloading:

```
python examples/resourceflow-server-addon/verify.py path/to/storage-core.jar path/to/resourceflow-automation.jar
```

JDK 21 must be on PATH, or pass `--jdk <JDK 21 home>`. The real game binding
`NetworkFlowRequests` belongs to the BD build and is not compiled by this standalone check.
