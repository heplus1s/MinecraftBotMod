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
Personal home-base NBT and camps are described below. Light-unit generation/UI and
naming stay in their queued packages.

## Continuous survival brain (pkg3)

The formal resident asks the local Ollama fast model for one next skill after
SUCCESS/BLOCKED/MISSING, or after 300 idle server ticks. The snapshot contains the
last result/reason, inventory timber/resources/food, hunger, loaded remembered shop
availability, current home/career stage and the four latest blocks. Replies must be
exact JSON with `next_skill` from the registry and a short `reason`. All choices
enter through `requestSkill`; live authority and skill safety checks remain decisive.

The existing `SOCIETYBOTS_OLLAMA` / `SOCIETYBOTS_OLLAMA_PLAN` settings, loopback port,
default fast `qwen3:30b-a3b` tag, 8192 context, thinking disabled and six-second deadline apply.
The independent planner defaults to `qwen3.8:27b`, 16384 context, thinking enabled and
a 45-second deadline; its current output is a PlanGate goal enum. See `model-adapters.md`
for environment overrides and the shared bounded async scheduler.
Each Bot has one pending survival request. Decisions are at least 40 ticks apart;
model requests are at least 100 ticks apart. Unavailable/invalid model replies use
deterministic rules immediately and back off model attempts for 600/1200/1800 ticks.
Disabled models use rules directly. Rules continue choosing skills during backoff.

Accepted player orders immediately interrupt autonomous work and cancel/invalidate
the survival request. Pending chat clarification, profession drafts, live-work model
requests, blueprint planning and military quick orders also gate selection. Explicit
action requests can displace queued/running survival model work. The server tick polls completed futures and applies responses
only after checking session, entity, world, registration stamp,
life and current priority. `/botmod autonomy-why` includes `brain_source=model|rules`,
pending state, next model tick, selected skill/reason and fallback cause; `SB_BRAIN`
records the actual request acceptance. Offline tests cover parsing, trigger timing,
preemption, scheduler cancellation/priority and unavailable-model fallback. Live
qwen3 and E-disk Case 5 acceptance remain in the queued validation package.

## Natural gathering orders and follow-ups (pkg4)

Formal Bot chat resolves names from the live directory at either end of a sentence,
including Chinese names, optional `@`/`＠`, width variants, punctuation, extra spaces
and polite prefixes. For example, `周禾去挖钻石`, `@周禾，帮我挖点钻石吧！`
and `帮我挖钻石 周禾` have the same target and intent. Canonical addressed text also
feeds the existing profession intake. Light-unit chat is handled in its queued package.

A gathering order starts without a location question: read an existing settled home
if its position passes the live safety checks, otherwise use the Bot's safe current
position. Intake reads homes without creating one; pkg5 also supplies a persisted
personal base when it passes the same safety checks. Unspecified quantities use the
bounded 256-item limit; an omitted depot permits keeping real harvest in inventory.
Explicit quantities and registered depots remain effective. Successful intake sends
one short Chinese acknowledgement. Missing tools, unsafe terrain or revoked staff
contracts still block work with an actual reason.

An unaddressed first work turn is held for up to 2400 ticks until the player supplies
a live name. Named and unambiguous nameless follow-ups share the same owner/worker
thread and order code for 2400 ticks after the latest change. `周禾 从你脚下挖`,
`周禾 改去东矿区`, bare named mine/forest labels and nearby loaded coordinates can
replace the location; another supported work intent can replace the task. Same-kind
retargets retain delivered counts and tracked real drops, invalidate old callbacks,
and replace the route. Accepted turns pass through `IndependentAutonomy.playerOrder`
to interrupt survival/boot planning. A thread or model response grants no authority.

Ambiguous gathering wording uses the fast model through the existing ACTION lane,
loopback `/api/chat`, queue bounds and its configured six-second HTTP deadline when enabled.
Proposals contain only target/intent/site; strict JSON, observed-name and text-grounding
checks reject invented fields, targets, locations, quoted commands and negations.
Unavailable, timed-out, busy or invalid responses use the same offline rules. Newer
accepted player turns invalidate older proposals before they can change an order.

Default starts and every gathering cut check loaded chunks, native villages, land,
blueprint reservations and construction/machinery surveys. No teleport or chunk
forcing is added; vanilla breaking, tools and existing inventory consumption execute
the job. Surveys remain conservative near buildings and machinery, and cannot prove
the provenance of every historical structure made entirely from natural blocks.
Validation for this package is offline parser/policy tests plus adapter bytecode
contracts; live Ollama, terrain and companion-mod acceptance remain in Case 1–5.

## Personal resident bases and progressive camps (pkg5 / t480u-2)

`ResidentHomeBases` saves UUID, dimension, block position, stage and temporary status
in the overworld PersistentState `societybots-personal-bases`. NBT reads do not inspect
the world. The autonomous resident loop checks at most ten sites in the current and
eight surrounding loaded chunks, once per 600 ticks. The entire camp and protection
margin must be loaded. It checks unclaimed land, modification/traversal rights, village
references, machinery/construction surveys, blueprint reservations and safe ground.
Natural grass/ferns may be cleared with vanilla breaking at work reach. Other residents'
persisted camps keep their space even while those residents are offline.

If no legal site qualifies, a safe current position is persisted as temporary and
retried later. Temporary bases authorize no building. An established base in another
dimension or an unloaded footprint remains recorded until it can be revalidated;
neither selection nor restart validation requests a chunk load. `defaultStart` reads a
safe existing paid home, then a safe personal base, then the Bot's safe current position.
`/botmod autonomy-why` includes the camp stage and current material/block reason.

Each idle camp step, or `advance_career` step, performs bounded work:

| Stage | Physical milestone |
| --- | --- |
| A | Inventory-backed crafting table, furnace, chest and a two-cell white bed. Existing live recipes consume logs/planks, stone and wool. Bed placement validates both cells and rolls back a partial write. |
| B | A plank windbreak and roof, plus three tilled and seeded wheat cells. Planks of any wood type are consumed. A real hoe loses durability; real wheat seeds are consumed. Vanilla dry farmland is allowed; existing water/rain hydrate it. A real filled water bucket can irrigate a closed basin built from real planks, leaving an empty bucket. Water placement obeys dimension rules. |
| C | The existing paid `VillageLandPurchases.acquireResidence` and home builder run after the physical camp milestones. Bank receipts, reserves and title approval remain required; a paid purchase already approved can continue if its new title overlaps the former wilderness camp. |
| SETTLED | A completed, title-backed home is observed through the existing `settledHome` path. |

Missing wool, seeds, tools, suitable soil or route access returns a dependency and
leaves normal survival work running. Items are never synthesized. Recipes use the
existing live recipe/inventory commit; construction and planting consume one physical
item only after successful world placement. Buildings, both bed halves, farmland,
crops and bucket water receive persistent construction witnesses. Witness comparison
permits furnace lighting, bed occupancy, crop growth and farmland moisture changes.
Every mutation rechecks loaded cells, land, reservations and nearby construction;
there is no chest inventory extraction in the camp path.

Accepted explicit player orders retain priority through `playerOrder`, the shared
preemption gates and the same stopped `WorkWalk` job used by autonomous movement.
Buyout/redemption locks remain authoritative. This package is verified offline with
candidate/milestone/consumption tests, binary NBT round trips and live-adapter bytecode
contracts. Real terrain, runtime Mixin health, companion-mod purchases and Case 1–5
remain the queued server acceptance work. Siting is conservative and historical builds
made only of unrecorded natural blocks retain the existing provenance limitation.

## On-demand light-worker tasks (pkg6)

The stable task IDs are `chop`, `gather`, `follow`, `rally`, `farm`, `haul`, `stop`.
Right-click an owned worker to select it, then speak directly, for example `过来跟我走`,
`在这里集合`, `去砍周围的树`, `去采集浆果`, `在这里种田`,
`把箱子里的东西搬过去`, or `停工`. `工人，...` also addresses a single nearby owned
worker when there is no selection. Ambiguous selection asks the player to select one.
The current ledger owner alone can direct a household worker; neutral civilians,
soldiers, personal-Bot employees, sale and redemption transitions do not accept these
player tasks. Chinese personal-name addressing belongs to the queued naming package.

Only this chat event requests an intent proposal. Enabled planning uses the existing
fast model configuration (default `qwen3:30b-a3b`), loopback `/api/chat`, ACTION lane,
queue bounds and six-second HTTP deadline, at most once per utterance. Disabled,
busy, unreachable, timed-out and invalid responses use deterministic rules, with no
retry. Idle and work ticks execute deterministic code and issue zero model requests.
The exact JSON object contains only `target` (the selected live unit UUID) and `task`.
Unknown/duplicate/extra fields, malformed JSON, invented units, unsupported task IDs,
negations, questions and quoted commands cannot authorize work. Named destinations,
coordinates and unsupported resources are rejected rather than substituted. A newer
utterance, UI assignment, contract change or stop invalidates older callbacks; replies
recheck owner, contract, world, life, loaded entity and proximity on the server thread.
Stop takes effect immediately while its optional proposal is pending.

`chop` selects nearby short rooted trees with natural leaves, top log first, and requires
a loaded, safe ground approach, sight and physical reach. `gather` collects mature
wilderness berry bushes. These tasks use vanilla loot, bounded cargo capacity and real
tool durability; cargo remains physical inventory and can subsequently be delivered
through an authorized haul order. Missing targets or full cargo stop productive work.
Farm uses the existing 3x3 wheat harvest/replant and real seed supply loop, defaulting
to nearby existing owned farmland and an owned supply/output container when available.
Haul uses the existing recorded source/destination boxes and transactional transfers;
set those two work points through the existing interaction first. These chat work sites
require the owner's actual land title and exclude native villages and blueprint sites.
Missing land, plots, boxes or materials produce an actual dependency acknowledgement.
Held tools are retained when switching to haul; stop retains all cargo and supplies.

Follow tracks the owner in the same dimension; rally holds the owner's position at
acceptance. Both use the existing loaded-only segmented terrain paths and watchdog.
Unloaded, forbidden or distant goals pause movement. Task, owner and anchor persist in
entity NBT and are revalidated against the ledger after loading. Natural harvesting
checks unclaimed land, village references, construction/machinery surveys, reservations
and persisted resident camps. There is no teleport or forced chunk loading. Existing
historical-natural-block provenance limits and conservative tree/site rejection remain.
Validation is offline parser, request-count, authorization, stale-stop lifecycle and
live-adapter bytecode testing; real Ollama, terrain and companion-mod acceptance remain
in pkg9. Spawn, purchase, billing, naming and offline redemption keep their existing paths.
