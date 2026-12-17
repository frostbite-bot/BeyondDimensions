# Network interface: active output in kits (development prototype)

The interface's **Send in kits** setting is off by default. Existing networks, filters, active
push and sided capabilities are unchanged in that state. Enable active push and kit mode on a
stationary interface, choose one Kit output face (front by default), and allow output on that face.

For example, mark the first slot with two copper ingots and the second with one tin. No copper is
actively sent while the tin is missing. As soon as both buffer slots contain the marked amounts,
one kit is removed from those visible slots into the interface's saved outgoing inventory. The
interface can send two copper and one tin only to the selected adjacent receiver. A blocked face never falls back to another face. The receiver need not accept the kit in order or atomically. This is a component supply policy, **not** a
multi-input machine's recipe insertion contract. Passive clients can still access the ordinary
buffer; use separate sides if active kit delivery is to be the only extraction path.

Only amounts the receiver reports actually accepting leave the interface's outgoing inventory.
A full destination leaves the rest pending. Changing templates cannot alter a staged kit. Closing
the screen does not cancel it. During a session, the target is the same face AND block-entity instance. Changing outlets, replacing the receiver (even with the same kind of block), turning kit mode off, or reloading an unfinished kit returns only undelivered goods to the visible buffer. A standard third-party capability has no stable identity across reloads. Active push must be stopped and restarted to acknowledge recovery before automatic output resumes. Stopping active push alone pauses the kit without canceling it if the same target remains. The
interface title above the slots reports waiting, pending lines, or disabled active push. Redstone
control pauses machine work as usual. Breaking the block returns remaining goods using its normal
compression-ball drop. Mounted Create interfaces do not dispatch; assembly saves the remaining
cargo for disassembly. No configuration card copies this inventory.

## Layers and limitations

* The generic Java API under `resourceflow-automation` has no Minecraft or BD dependency:
  `PulseGraph` defines a finite directed control graph; a caller owns the cursor and supplies a
  step budget; blocked nodes wait and yielding edges resume next tick. `Delivery` owns actual
  in-flight quantities and retries blocked lines fairly. The example `KitController` composes
  these: waiting for all marks → sending → waiting for a new kit next work cycle. Third-party mods
  may provide their own resource identities and graphs.
* Key and amount are separate. Origin ownership is explicit: `Delivery` is not a second copy
  of arbitrary inventories, and a successful simulation is not an acquisition. NeoForge/other
  handlers must give truthful receipts and not throw after mutating. Independently saved
  external chunks are not a distributed transaction. This does not guarantee recovery across
  hard process failure in the middle of a foreign write.
* Graph fuel bounds **library transitions**, not time spent inside third-party callbacks.
  The BD adapter also bounds line and slot attempts per adjacent handler. No solver is shipped
  by this prototype: a graph cycle can be stored/stepped, but a cyclic recipe cannot start
  without usable inputs and catalysts. If A is the initial cursor and only B is seeded, finding a different entry node is the planner’s responsibility.
* This slice does not yet offer global route search, player-authored recipe graphs, inventory
  reservations, remote relay nodes, or arbitrary machine completion tracking.

## Acceptance

`./gradlew :resourceflow-automation:verifyFlow build` runs pure Java checks then builds BD.
Verify the release JAR contains the library under `META-INF/jarjar/`, plus an entry for it in
the JarJar selector metadata. Installing BD should not require putting an extra JAR in mods/.

The command `./gradlew -PflowGameTest runGameTestServer` enables the optional actual-block tests for side changes, partial delivery, NBT reconstruction and break drops. NBT reconstruction is not a cold process restart.

In a disposable development world, configure two marks (copper ×2 and tin ×1). Try one missing
mark, a full chest, a receiver that partially accepts, changing a mark mid-delivery, reopening
the world before resuming, switching the mode off with a full/empty interface, breaking an
interface with pending cargo, and assembling/disassembling one on a Create contraption. Compare
**source + interface buffer + in-flight rows + all receiver inventories** before/after.

Optional Create acceptance: add `-PflowCreateGameTest` to that GameTest command. This loads
Create only for that opt-in run and covers its registered mount/codec/unmount entry points.
It does not replace manual acceptance of a real assembled, moving contraption, destruction,
or a full server restart.

默认 flowGameTest 验收只加载 BD 的必要依赖、独立 ResourceFlow 示例模组及显式指定的 Create 对照，避免无关开发包污染结果。附加 -PflowFullDevRuntime 可用日常完整可选模组组合复查，不影响平时的 IDEA 运行或玩家包。
