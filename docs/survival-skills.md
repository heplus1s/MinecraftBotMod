# Formal resident survival skills (pkg2)

`SurvivalSkills.ids()` exposes the stable registry. On the Minecraft server thread,
call `IndependentAutonomy.requestSkill(bot, id)`. Accepted actions return `RUNNING`;
the existing tick loop executes them. `lastSkillResult(bot)` retains the last terminal
`Result(skill, status, reason, tick)` through the following fallback action.
`SUCCESS` means a bounded action completed, `MISSING` names a dependency/site, and
`BLOCKED` reports authority, safety, preemption, or execution failure. Unknown IDs
throw `IllegalArgumentException`. The hook does not start a model request.

| ID | Execution |
| --- | --- |
| `chop_tree` | Snapshot a rooted tree with natural leaves, validate approaches to every connected log, cut top down with vanilla breaking, then walk to drops. Inventory gain is checked before success. Crowns beyond the bounded walking/reach envelope are left intact. |
| `mine_resource` | Exposed coal/iron/copper/diamond with a suitable real tool; otherwise a descending switchback through surveyed unclaimed wilderness. Cobble is a useful bounded result. Every cut rechecks fluids, falling blocks, protected supports, authority, construction, loaded chunks and tool suitability. |
| `craft_and_smelt` | Existing live recipes and inventory consumption for a bench, wooden/stone/iron tools and furnace. Real furnace ticks smelt raw iron and logs into charcoal; coal, charcoal or planks supply real fuel. Resource acquisition runs as dependencies. |
| `forage_and_eat` | Route to mature wilderness berries. Existing `ResidentSurvival` harvest, pickup and vanilla eating remain authoritative; completion waits for safe hunger. |
| `explore_wilderness` | Walk to loaded, surveyed wilderness at a terrain-selected height; the boot anchor no longer cages scouting at 24 blocks. |
| `sell_at_shop` | Remember up to 16 live registered counters observed within 48 blocks. Counter-relative heights and collision/ray checks select a stand. Existing `WorkWalk` segments across steps/slopes, then the live shop observation and sale API consume harvested inventory. |
| `advance_career` | Call the existing paid land/home builder, bank-backed neutral-worker purchase, and qualified nobility application paths. Each call advances one bounded stage. |

Explicit work assignments, contracts, construction, military and profession orders
gate both the public request and autonomous tick path. Buyout/redemption locks and
self-care retain their existing authority gates. Station placement now records its
existing construction witness, so a resident's own bench does not make its wilderness
survey reject the starter mining dependency.

Shop memory is session-local and dimension-scoped; unloaded entries are retained but
never traversed or queried as live counters. A loaded stale/replaced/unregistered
marker is discarded. Trade still requires a live registered marker, four-block reach
and line of sight. Remembering a site grants no trade or land permission.

Validation is offline: registry/result tests, 48-block memory and height/routing tests,
and bytecode checks of live adapter gates, plus the existing full suite. E-disk terrain
and real companion-mod settlement acceptance remain in the queued packages. Wilderness
and natural-tree recognition use the project's construction/village surveys and live
block observations; old unrecorded structures made solely from natural blocks have no
complete placement history. Tall/inaccessible crowns, unloaded mine edges, missing
resources and unapproved land safely report a dependency/block instead of forcing work.
Home-base NBT, continuous model planning, light-unit generation/UI and naming stay in
their queued packages.
