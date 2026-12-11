# t498u Stage 3 engineering increment

Status: **partial acceptance**. `Stage3AcceptanceTest` has three enabled, failing gates for live TNT execution, lord workforce dispatch, and BankMod tribute mandates. The ordinary regression suite and the implemented policy/queue tests pass. This increment is not a completed Stage 3 release.

## External fortification installation

Active source pack: `external/bot2-fortification-pack/blueprints/buildings/`; manifest: `external/bot2-fortification-pack/fortification-manifest.json`. The checked local pack has **20 active NBT modules**, four parts for each of five tiers. Another 20 NBTs are backups under `backup-before-walkway-fix/`; do not install these. Do not regenerate the pack. Its local README and manifest assembly rules remain authoritative.

The runtime reads the server's `config/societybots/blueprints/fortification-manifest.json`. Manifest `relative_path` entries are resolved relative to that directory, for example `buildings/t0_basic/ft0_earth_wall_stairs.nbt`. Install on the server before planning:

```sh
serverBlueprintDir=/absolute/path/to/server/config/societybots/blueprints
mkdir -p "$serverBlueprintDir"
cp -R external/bot2-fortification-pack/blueprints/buildings "$serverBlueprintDir/"
cp external/bot2-fortification-pack/fortification-manifest.json "$serverBlueprintDir/"
```

If a `buildings` directory already exists, merge the pack's tier directories rather than nesting another `buildings` directory or replacing the server's catalog. NBTs remain external; Gradle rejects a remapped JAR containing an NBT entry. No structures are copied into resources or baked into a JAR.

The loader checks containment, ordinary files, manifest completeness, dimensions, and the existing vanilla-only blueprint validation. Existing catalog styles and buildings contribute to the town's choice and bounding envelope. Fortification components are excluded from ordinary house selection.

## Commands

All commands are beneath `/botmod engineering` and require a live human player. Coordinates accept Minecraft's normal absolute/relative block-position syntax. Project authority, current contracts, loaded chunks, and physical containers are rechecked during work.

- `fortify <foreman> <warehouse x y z> <staging x y z> <planned-min x y z> <planned-max x y z> <preference>` starts an external-pack ring using an idle contracted foreman and at least two idle, owned light workers near staging. The supplied rectangle joins the owner's existing/planned building envelope. Example preference: `砂岩 预算 10000`, `T3 budget=20000`, or `auto`. Explicit material wins; the budget is an upper bound on the full manifest cost estimate, including foundations and connecting stairs. The server checks actual material purchases separately.
- `revise <project-prefix> <layout-json>` replaces the pending layout of an explicit, non-escrow project. Module offsets in this command are absolute world coordinates (origin zero). Completed blocks remain accounted for, conflicting changes fail, and stale placement leases are discarded. Hosted escrow terms and autonomous town projects retain their existing owner workflows.
- `excavate <workers> <min x y z> <max x y z> <supply x y z> <dump x y z>` creates an inclusive, top-down regional job. `workers` is comma-separated online Bot names or UUIDs; light workers use UUIDs.
- `flatten` has the same arguments and preserves the lower supplied Y plane, digging from `minY + 1` through `maxY`. Supply the survey's top bound explicitly.
- `clear` has the excavation arguments followed by a comma-separated exact block-ID whitelist, for example `minecraft:scaffolding,minecraft:oak_log,minecraft:oak_leaves`. Only those block kinds are cleared.
- `cancel <project-prefix>` cancels an owned job; physical blocks and inventories remain.
- `business <lord>` shows BotMod business statistics for yourself, or for another player/Bot when OP.
- `blast` reports that world execution is unavailable and performs no world or inventory mutation.

## Implemented behavior

Large blueprint layouts no longer use the former eight-module, ±32-cell, 12,000-cell, or 80,000-volume guards. The parser still validates schema, integer bounds, catalog IDs, palette and rotation. Layers contain shards of at most 256 cells; all shards of the preceding height layer form a compact DAG barrier. Candidate selection rotates across shards so an obstructed shard does not starve peers. A server-wide budget permits at most eight placed cells and four dug cells per tick across blueprint/scaffold/regional work. Door and bed partners count as two placed cells.

Project saves retain each shard's identity, dependency boundary and completion bitmap. Old flat saves migrate on write. Loading validates the shard DAG and bounds; leases are reacquired. Project settlement accepts positive Java-int cell counts with the existing payout rounding discipline. Light workers use the existing path segmenter for long projects. Higher layers request physical dirt stock from staging and use the existing `ScaffoldUp`/`ScaffoldTearDown` atoms; per-worker scaffold debt is persisted and permits are rechecked on placement and cleanup. Obstructed or unstocked access pauses. Cancellation preserves physical scaffold blocks; it does not erase them or return fictional materials.

Tier defaults use available notes: T0 below 500, T1 from 500, T2 from 2,000, T3 from 10,000, T4 from 50,000. These are BotMod planning policy thresholds, not BankMod prices. Explicit material and budget preferences override automatic tier selection. The ring derives independent Nx and Nz counts from the building envelope. It conservatively widens its orthogonal rectangle around surveyed trees, fluids and block entities touching the perimeter. Module bases follow local terrain; foundations extend down to surveyed surfaces. Touching wall, gate-roof and tower modules with different walkway heights receive connecting parapet stairs. A rise exceeding its available run fails planning and requires a wider plan or prior excavation. North-wall access stairs use the pack's rotation-zero rule; the immediate south-gate inner exit is protected.

Ordinary lords prefer castle/fortress catalog entries for the first residence and attempt the ring before further town expansion. Rich lords and kings finish the town's existing city phases before attempting the enclosing ring. Town fortification jobs and completion state are persisted. Insufficient stock, reserve, land or terrain access postpones the job; it grants no land and invents no material.

Regional jobs survey with a shared 128-cell tick budget before digging. Adjacent water/lava must be sealed using stocked cobblestone; waterlogged structures are not overwritten. Loaded land authority and the job's territory epoch are rechecked. Digging is top-down, uses actual pickaxes and block hardness, and pauses for block entities, unbreakable blocks, occupied footing, gravity hazards or unreachable targets. Ordinary Bots keep their current contracts, wages, survival priorities and rest shifts; light workers keep their ownership, food and health checks. Actual drops/cargo travel to the dump. A full dump pauses hauling. Jobs save region, whitelist, workers/contracts, survey cursor, seal targets, pickup areas and progress.

Lord shop sales reserve self-use stock and material already committed to building projects. Existing `ShopOutputSale` quote/execute paths own inventory settlement and BankMod proceeds. BotMod records confirmed sale statistics and snapshots real BankMod cash into payroll reserve, expansion and fortification buckets, in that priority order. Buckets are statistics, not additional accounts or spend authorization.

## Remaining acceptance gaps

1. Controlled TNT has tested fail-closed authority, echoed bounds/count/code plus second confirmation, a complete six-block boundary inset check, survival-consumable gating, one-to-four serial batches, retreat and clearance barriers, revocation, and tick-health gating. There is **no physical `ControlledBlast.Port`** implementing survival-legal remote ignition and evacuation, so TNT remains disabled. No explosion protections are bypassed.
2. The three-role production rotation is tested, but lord-owned miners/lumber/farm workforce dispatch, surplus pickup and delivery to the existing sale path are not connected. Existing independent lord mining sales work; that is not the requested complete earning loop.
3. The local BankMod reference exposes `ModuleAccounts` human-approved payment mandates and `MarketSettlement` transfers, but no periodic net-inflow tribute API for Bot vassals. Fealty is reconciled into durable BotMod **intent** records (10%, one game day); these are not bank mandates and cannot debit anything. The pure mandate lifecycle/rate/period/receipt tests use a test bank. Creating/revoking an actual periodic BankMod mandate and posting verified period-net-inflow tribute remain blocked. `ModuleAccounts.authenticated()`, redemption and BankMod UI are untouched.

No live Minecraft server or companion BankMod/MarketMod/ShopMod was exercised during this increment. Offline tests and static live-wiring checks do not establish live-world completion. Follow-up verification should include a tall, large construction reload; a sloped ring with gate/corner height changes; and multi-worker excavation with flowing liquids and a full dump.
