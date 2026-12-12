# t499u dig footing diagnosis 2026-12-12 Asia/Shanghai

## Proven live excavate
- Job 6940f5d6 bounds min(1036,86,1036) max(1040,88,1040), surveyed=75, seals=[], done=[] then dig advanced.
- After parking 魏河 at west edge 1035.5,90,1038.5 (outside plan), dirt 75→74 at 12:50:23, then →70 by 12:51:19; Cargo dirt Count:5.
- Evidence: t499u-excavate-edge-125002.json, t499u-excavate-live-125038.json on iso evidence dir.

## Root cause (not camp pathGoal)
- SB_ARRIVAL target_cell camp (1504,90,1498) is pathGoal-null IDLE observation fallback; workers were in dig pits.
- safeDig refuses: entity in Box(p).stretch(0,2,0), or p.equals(actor.getBlockPos().down()).
- engineeringApproach targets dig cell center; arrival within 3.0 often stands ON dig cells → perpetual safeDig fail while lightTick returns true (claims worker).
- Standing outside claim (e.g. 1042) can also fail blueprintCorridor at i=0 if mayTraverse/allowed false at current pos.

## Suggested code fix (Codex, no ephemeral)
In RegionalWorks.lightTick (and botTick walk target): approach an adjacent standable footing outside the dig cell (or interaction pos), not the dig BlockPos center; keep safeDig footing rule.
Optional: next() should `continue` when !allowed(p) instead of `return null`.

## Do not
- Count tp/setblock/item replace as excavation evidence.
- Touch main / BankMod / formal ports.
