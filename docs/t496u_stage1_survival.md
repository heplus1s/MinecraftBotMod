# t496u Stage 1: survival engine core and household civilian buyout

Design input: `evidence/t496u/server-survival-engine-design.md`, read in full. This implementation is original project code. No third-party pathfinder source or new dependency is included.

## Server execution

`IndependentAutonomy` retains the existing high-level skills, explicit-order gates, pickup accounting, land/construction authority and ordinary fake-player eligibility. Its work, pickup, scout and shop movement now use `SurvivalWalk`, which captures a read-only window on the server thread and submits it to `PathGateway`. Existing explicit-work callers retain the deprecated `WorkWalk` adapter.

`TargetScanner` advances through bot-centered rings 8, 16, 32 and 64, at most 48 sampled blocks per selection tick. Incremental six-connected components require a rooted log trunk connected to non-persistent leaves; persistent leaves do not join the component. The scanner recognizes ore blocks, farmland and mature berry bushes. Distance ranking is followed by a cheap loaded, permitted approach check before a path is requested. Tree surveys and failure floods are incremental. The former seven-block scan and home-anchor filter are removed.

`FailureBlacklist` counts failures, expires generations after 400 ticks and propagates through six-connected logs or the same ore kind (bounded to ±8 horizontally, ±32 vertically). `ProgressWatch` detects 120 ticks without 0.1-block displacement and 10 ticks without digging progress. `EscapeController` escalates WORK → WANDER_SHORT → WANDER_EXTEND → ABANDON_REGION → COOLDOWN. Food and safety suspension reset progress clocks and extend travel/skill deadlines.

`PriorityScheduler` selects Safety (100), Flee (80), Food (60), then Work (40). Existing `ResidentSurvival` performs hazard retreat/eating; the scheduler suspends the recursive Work tree while those actions own the motor. Food has its own forage subtree so the Work target and material dependencies survive interruption. Accepted explicit orders cancel the active survival tree. `ResourceTask`/`CraftTask` supply logs, planks, sticks, crafting tables and wooden/stone tools from actual inventory and vanilla recipes. Hand collection bootstraps the first log before an axe is available.

## Path and motion limits

- Shared server pool: 2–4 daemon workers, bounded queue of 64; each request is capped at 512 expansions. Workers receive immutable positions, block data and budget tokens, never a world or player.
- Snapshot: 15 × 15 × 9 cells, at most 96 capture cells per bot per tick. Longer trips are segmented and resnapshotted.
- Server-wide per-tick caps: 2,000 node tokens, 1,500 scan tokens, 60 work action tokens; each actor receives at most one work mutation/equipment action token per tick. Resident iteration rotates to share scan capacity.
- WALK / ASCEND / DESCEND / PILLAR have positive physical costs. Required soft-block removal adds mining time to the edge cost. Full obstructions and unavailable cells remain forbidden. The heuristic lower bound accounts for combined vertical/horizontal steps.
- Standability samples the actual 0.6-wide body at four corners (half-width 0.3), requiring three supported corners. Live movement checks feet, headroom, permissions, fluids, endpoint support and horizontal crossings again.
- `CarpetMotion` remains a server-only fake-player adapter, extended with jump/sneak control. Dirt pillars use normal server block interaction and real inventory. `ScaffoldUp` records exact temporary block debt; `ScaffoldTearDown` removes it in reverse order when safely reachable and unoccupied. Cleanup first tries to step off its own support; it retains debt rather than breaking an occupied support.
- Every 20 ticks, `SB_SURVIVAL` logs measured server MSPT plus `pathQueueDepth`, `nodeExpansions`, `blockScans` and `motorActions`. Live throughput has not been measured.

## Sale root cause and correction

Read-only BankMod inspection proved that `BankBooks.postLightUnitSale(..., personal=false)` checks the household wage mandate but checks and debits `balanceExact(buyer, "note")`, the buyer's personal savings UUID. The funded household has a different module-account UUID. This explains an INSUFFICIENT receipt with household note balance 300.

For human purchases of ownerless civilians (including recruitment/capture cases), the confirmed action now authorizes a distinct one-shot 10-note household grant to the unit, in addition to the existing recurring 1-note wage grant. The exact contract and operation are saved in the existing staged light-unit sale row before payment. `HouseholdBank` invokes the existing `ModuleAccounts.paymentReceipt/postPayment` API with addon `societybots`, purpose `household`, owner/local key = buyer, currency `note`, amount 10. A genuine module-payment PAID receipt is the successful buyout receipt; no legacy `light-unit-sale` receipt is fabricated or rewritten.

Settlement checks both historical sale receipts and the new household receipt before posting. A persisted PAID household receipt is delivered even if authority expires after the debit and before recovery. Unknown outcomes remain pending; INSUFFICIENT/DENIED never transfer ownership. Repeated exact operations do not debit twice. Existing declined legacy operations stay declined; a new confirmed purchase uses fresh operation IDs. Bot-personal purchases and existing owned-unit resale settlement keep their existing bridge.

BankMod source is unchanged. Offline redemption, `ModuleAccounts.authenticated()`, roster/payroll formats and light-unit safety tests retain their existing implementations.

## Offline verification

Use Java 17 at `/tmp/t470u-java17/jdk-17.0.21.1+2/Contents/Home`:

```
./gradlew --no-daemon --rerun-tasks coreChecks test
./gradlew --no-daemon remapJar
```

New tests cover TTL/counts/whole-tree flooding, escape phases, progress windows, all four edge types, clearing cost, fractional AABB support, immutable async snapshots, shared budgets, recursive preemption/resume, material/tool recursion, scaffold debt, progressive natural-tree recognition, household 300→290 / exactly 10 / truly insufficient, receipt replay and durable ownership. Adapter tests assert that autonomy no longer invokes WorkWalk, snapshot search has no Minecraft dependency, and paid household receipts precede new payment attempts. Three legacy adapter expectations now name the replacement survival route; legacy terrain-policy checks remain.

Two additional tests load the existing read-only BankMod compiled ledger classes and execute real module-payment debit, serialization, receipt replay and invariant checks at balances 300 and 9. Their reference-class location is configurable with `societybots.bankReferenceClasses`; they skip only when that optional companion reference is absent. No BankMod classes are shipped in the BotMod JAR.

Final counts, artifact hash and commit are recorded in `codex_logs/t496u_stage1_DONE.txt`. Runtime QA: **live NOT RUN**. Stage 2–4 routing, fortification, fealty and blueprint work are outside this change.
