# t498u Stage 3 engineering increment

Status: **offline acceptance closed**. The full regression suite, all three unchanged `Stage3AcceptanceTest` gates, `coreChecks`, and `remapJar` pass. The runtime adapters below retain survival, land, ownership, and Bank authorization boundaries.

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
- `blast quote <min x y z> <max x y z> <lever x y z> <x,y,z[;x,y,z...]>` quotes 1–4 distinct TNT positions within the bounds. Prepare an unpowered redstone circuit from an authorized lever more than 17 blocks from every position. A live human lord/OP in survival must enter `blast confirm <code>` after the echoed bounds/count/code. Carry actual TNT, approach each support so its top is visible within 4.5 blocks, then retreat to the lever. All living entities must leave the conservative 16-block blast envelope before ignition. Vanilla lever interaction powers the circuit; the port requires observed priming of every TNT position. After fuses finish, approach surviving TNT and item drops for survival breaking/pickup. A full inventory or unloaded area delays clearance. `blast` reports phase; `blast cancel` revokes ignition and retains a physical clearance barrier. Quotes expire after 12,000 ticks. A restart discards confirmations and retains physical blocks and items.
- `tribute activate <cap>` explicitly approves a pending human vassal’s mandate with an integer note cap for one 24,000-tick earning period and a 200-tick settlement window. Accepted human fealty already approves the displayed default cap of one note. Only the live account owner can authorize; bot accounts retain BankMod’s existing authentication boundary.

## Implemented behavior

Large blueprint layouts no longer use the former eight-module, ±32-cell, 12,000-cell, or 80,000-volume guards. The parser still validates schema, integer bounds, catalog IDs, palette and rotation. Layers contain shards of at most 256 cells; all shards of the preceding height layer form a compact DAG barrier. Candidate selection rotates across shards so an obstructed shard does not starve peers. A server-wide budget permits at most eight placed cells and four dug cells per tick across blueprint/scaffold/regional work. Door and bed partners count as two placed cells.

Project saves retain each shard's identity, dependency boundary and completion bitmap. Old flat saves migrate on write. Loading validates the shard DAG and bounds; leases are reacquired. Project settlement accepts positive Java-int cell counts with the existing payout rounding discipline. Light workers use the existing path segmenter for long projects. Higher layers request physical dirt stock from staging and use the existing `ScaffoldUp`/`ScaffoldTearDown` atoms; per-worker scaffold debt is persisted and permits are rechecked on placement and cleanup. Obstructed or unstocked access pauses. Cancellation preserves physical scaffold blocks; it does not erase them or return fictional materials.

Tier defaults use available notes: T0 below 500, T1 from 500, T2 from 2,000, T3 from 10,000, T4 from 50,000. These are BotMod planning policy thresholds, not BankMod prices. Explicit material and budget preferences override automatic tier selection. The ring derives independent Nx and Nz counts from the building envelope. It conservatively widens its orthogonal rectangle around surveyed trees, fluids and block entities touching the perimeter. Module bases follow local terrain; foundations extend down to surveyed surfaces. Touching wall, gate-roof and tower modules with different walkway heights receive connecting parapet stairs. A rise exceeding its available run fails planning and requires a wider plan or prior excavation. North-wall access stairs use the pack's rotation-zero rule; the immediate south-gate inner exit is protected.

Ordinary lords prefer castle/fortress catalog entries for the first residence and attempt the ring before further town expansion. Rich lords and kings finish the town's existing city phases before attempting the enclosing ring. Town fortification jobs and completion state are persisted. Insufficient stock, reserve, land or terrain access postpones the job; it grants no land and invents no material.

Regional jobs survey with a shared 128-cell tick budget before digging. Adjacent water/lava must be sealed using stocked cobblestone; waterlogged structures are not overwritten. Loaded land authority and the job's territory epoch are rechecked. Digging is top-down, uses actual pickaxes and block hardness, and pauses for block entities, unbreakable blocks, occupied footing, gravity hazards or unreachable targets. Ordinary Bots keep their current contracts, wages, survival priorities and rest shifts; light workers keep their ownership, food and health checks. Actual drops/cargo travel to the dump. A full dump pauses hauling. Jobs save region, whitelist, workers/contracts, survey cursor, seal targets, pickup areas and progress.

Lord shop sales reserve self-use stock and material already committed to building projects. Existing `ShopOutputSale` quote/execute paths own inventory settlement and BankMod proceeds. BotMod records confirmed sale statistics and snapshots real BankMod cash into payroll reserve, expansion and fortification buckets, in that priority order. Buckets are statistics, not additional accounts or spend authorization.

## Production and tribute adapters

Every 100 server ticks, each online eligible lord calls `LordEconomy.schedule(day, workerSlot)` over its nearby owned light workforce, sorted by unit UUID. Idle workers without explicit, regional, blueprint, or military assignments may receive bounded mining, lumber, or wheat jobs. Jobs use loaded authorized natural targets, real stocked pickaxes/axes, tool durability and hardness progress, vanilla drops, physical cargo, food/health gates, and the shared mutation throttle. Wheat harvest replants from actual seed drops. Each job ends after eight harvests or a 2,400-tick work window and delivers cargo to an authorized physical container. Unavailable supplies, routes, land or container space pause work. Cargo and tools use the entity’s existing persisted inventories; volatile jobs are reacquired after restart.

When a lord is physically within three blocks of the output depot, surplus pickup retains 32 self-use items plus committed building stock and moves at most eight actual items into its inventory. For ordinary Bot lords at a registered shop counter, the existing `ShopOutputSale` quote/execute protocol owns inventory settlement and proceeds. `sold` records only successful sale receipts. An uncertain Shop result persists a market fence and pauses automatic sales for operator reconciliation. This adapter does not create balances or route a lord to a depot/counter automatically.

Fealty acceptance immediately reconciles mandates; LEAVE immediately calls revoke, with tick reconciliation retrying unresolved revocations. A replacement liege waits until the old grant is revoked. `TributeMandate.activate` calls the existing human-approved `HouseholdBank.authorize` API, scoped to the exact vassal, liege and mandate UUID, with a finite cap and expiry. The default policy is 10% per 24,000 ticks, within the tested 5–15% range. Bank refusal leaves PENDING; missing owner/API on revocation leaves REVOKING.

BotMod records the real household balance at activation and at the completed period boundary through `ModuleAccounts.centralBalance`. Both exact decimal snapshots persist by mandate UUID and world tick in LordBusiness NBT. The base is `max(0, closing - opening)`; tribute is the mandate percent rounded down to whole notes. Missing observations leave the period unavailable. The every-tick settlement driver captures the boundary and calls `LordEconomy.due` / `settle`, using `paymentReceipt` before an authorized `postPayment` for the exact due. The finite grant expires 200 ticks after the earning period, then requires fresh human approval; BankMod enforces its cap. See [the snapshot implementation](../BANKMOD_NETINFLOW_BLOCK.md) for persistence, receipt mapping and missed-boundary behavior.

## Verification scope

Full build output, JUnit XML, the remapped JAR and checksum, unchanged acceptance-test hashes, and the LightUnitEntity comparison against `8081da1` are saved under `codex_logs/t498u_stage3_close_artifacts/`; the completion record is `evidence/t498u/STAGE3_CLOSED.done`. The five light safety areas retain corridor checks, owner/authority validation, equipment/drop handling, blocked pauses, and scoped blueprint execution. Scaffold entry now follows loaded/authorized corridor validation; segmented project approach remains.

These are offline tests and adapter checks. A live Minecraft server and companion services were not exercised in this closure run.
