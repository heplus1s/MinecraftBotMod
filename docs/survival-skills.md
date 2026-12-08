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
Home-base NBT, light-unit generation/UI and naming stay in
their queued packages.

## Continuous survival brain (pkg3)

The formal resident asks the existing local Ollama planner for one next skill after
SUCCESS/BLOCKED/MISSING, or after 300 idle server ticks. The snapshot contains the
last result/reason, inventory timber/resources/food, hunger, loaded remembered shop
availability, current home/career stage and the four latest blocks. Replies must be
exact JSON with `next_skill` from the registry and a short `reason`. All choices
enter through `requestSkill`; live authority and skill safety checks remain decisive.

The existing `SOCIETYBOTS_OLLAMA` / `SOCIETYBOTS_OLLAMA_PLAN` settings, loopback port,
default `qwen3:4b` tag, async `/api/chat` transport and eight-second deadline apply.
Each Bot has one pending survival request. Decisions are at least 40 ticks apart;
model requests are at least 100 ticks apart. Unavailable/invalid model replies use
deterministic rules immediately and back off model attempts for 600/1200/1800 ticks.
Disabled models use rules directly. Rules continue choosing skills during backoff.

Accepted player orders immediately interrupt autonomous work and cancel/invalidate
the survival request. Pending chat clarification, profession drafts, live-work model
requests, blueprint planning and military quick orders also gate selection. Explicit
action requests can displace queued/running survival model work. Responses are applied
on the server thread only after checking session, entity, world, registration stamp,
life and current priority. `/botmod autonomy-why` includes `brain_source=model|rules`,
pending state, next model tick, selected skill/reason and fallback cause; `SB_BRAIN`
records the actual request acceptance. Offline tests cover parsing, trigger timing,
preemption, scheduler cancellation/priority and unavailable-model fallback. Live
qwen3 and E-disk Case 5 acceptance remain in the queued validation package.
