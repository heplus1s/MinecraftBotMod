# Package 6: durable affiliation and project hosting

Version: 0.1.8-living-ecosystem.5, sourced from mod_version in gradle.properties.

ManagedEmployees stores owner, actor, signed contract, profession, site and full pinned position in the overworld PersistentState societybots_managed_employees. SERVER_STARTED loads it. Owner/actor presence, current seat and contract, registered pin, and the Package 5 arbitration gates are still checked before direction. Runtime cooldowns reset on restart; affiliation does not.

NobleRecruitment uses only FREE/LORD/KING. FREE retains the existing four personal workers; LORD caps owned plus pending purchases at three; KING retains four. This deliberately conservative difference does not waive settled residence, verified savings and wage reserves, FREE_AUTONOMY, recruitment seals, real nearby workers, or LightBotOwnerBank receipts. beginBotPurchase remains the only purchase path and the cap counts pending purchases too.

## Previous homes

OldHousePolicy.AUTO_SALE_PROBABILITY = 0.25 (25%). After the replacement home finishes, a completed previous owned low-level home is automatically offered with that probability. Multi-chunk footprints are recorded as NOT_SINGLE_CHUNK. Houses above T1 are recorded as NOT_LOW_LEVEL. If the replacement residence uses the same claim chunk, CURRENT_HOME_SHARES_CHUNK blocks transfer so selling the old house cannot convey the new one. Non-selected houses remain UNSOLD_PROBABILITY. No old blocks are deleted. The old footprint remains reserved while unsold. Offers and blocked reasons survive in societybots_old_home_sales NBT.

Commands (an operator may use vanilla execute-as for a resident owner):

- /botmod oldhome status: own offer IDs, observable status and probability.
- /botmod oldhome offer <id>: explicitly offer a qualifying previous house without a random gate.
- /botmod oldhome accept <id>: accept an owner-listed deed offer in the same dimension. The actual deed operation uses ONLY LandApi.transferIndependentSingleChunkPeaceful. LandMod decides independent/private/single-chunk/contiguous-homestead and peace eligibility. No whole homestead transfer is attempted. BotMod verifies the resulting owner through the existing claimAt interface; unknown responses remain observable.

Housing payment integration is pending explicit approval following automatic review rejection. Current offers transfer deeds only; do not describe them as a completed paid sale. No BankMod or LandMod sources or interfaces were added.

## Direct project hosting

- /botmod project catalog lists the existing catalog IDs; quote IDs containing spaces.
- /botmod project start <foreman> <template> <origin x y z> <warehouse x y z> <staging x y z> <amount> <currency>
- /botmod project cancel <id-prefix>

The start command needs the owner's existing signed BUILDER foreman contract and at least two eligible existing light workers. Amount is a positive integer currency quantity. It compiles the entire selected catalog template through existing compile/add and construction work. Existing 12,000-cell/80,000-volume safety bounds and material/container/land checks remain. It never calls requestBlueprint or the action model. The existing plan path also recognizes an exact catalog ID directly, with a deterministic quote of template.blockCount() note.

Escrow id is botmod:project:<project UUID>; operation IDs append :freeze, :release or :settle. Each actual construction worker has a deterministic :permit:<worker UUID> permit ID for the whole blueprint bounding box. All identities, owner/foreman employment, amount, currency, cancellation, timeout, queue, completed-cell bitset and crew are saved in the existing per-dimension societybots_blueprint_projects PersistentState. A seven-game-day (168000-tick) project timeout persists; it is not reset by restart.

On graceful stop, normal world PersistentState saving retains progress. Escrow stays frozen. On start, readiness resets to PREPARING and the server tick checks the SAME escrow receipt (including parties, currency and amount), re-grants the SAME permits, and continues remaining existing construction work when the owner, contracted foreman and crew are available. Short work leases are intentionally reacquired. Unloaded worlds/workers pause; no second contract/payment is created. Permits tick every server tick, and hosting checks run every 20 ticks. Placement rechecks the actual contractor permit; container access keeps the original explicit-work checks and never borrows placement authority.

Completion revokes permits and releases escrow. Explicit cancellation, timeout, revoked employment or ownership invalidation stops placement, revokes permits and settles the completed-cell fraction; BankMod floors frozen amount times ratio to the payee and refunds the remainder to the payer's original bucket. Cancellation keeps a durable pending row until companion results are confirmed. Graceful server shutdown means pause/resume, while cancelling mid-build means proportional settlement. Partial blocks and physical inventory remain.

Companion integration uses runtime reflection only. Missing or mismatched APIs, authority registration failures and uncertain receipts fail closed. Peace authority reports UNKNOWN without readable war/occupation/title evidence, CONTESTED for occupation and WARTIME for a non-ended campaign. Construction authority validates the durable permit ID, current foreman employment, project lifetime and frozen receipt. These paths require a live companion-mod smoke test; unit reflection fixtures do not prove external deployment compatibility.

Logs: SB_MANAGED_MODE invalid saved affiliation; SB_OLD_HOME id={} owner={} status={} auto_sale_probability={}; SB_HOSTED_PROJECT contract={} status={}. Hosted states include PREPARING, ACTIVE, WAITING_ESCROW_OR_PERMIT, CANCEL_PENDING, SETTLEMENT_PENDING, RELEASED and SETTLED; API/authority uncertainty is explicit. Existing construction material and completion messages remain.
