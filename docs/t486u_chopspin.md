# Case1 y=89 scout substitute admission

During a scout cooldown, `IndependentAutonomyScout` remembers terminal `MISSING`
and `BLOCKED` results for substitute skills. Automatic admission checks that
memory for both explore fallbacks and direct brain proposals. Local alternatives
are wood when timber is below 16, crafting when starter tools are missing, then
mining. Failed alternatives are skipped; foraging is never added as a fallback.
Explicit skill requests retain their existing authority and scout admission gates.

When no eligible alternative remains, `applyDecision` starts no skill and records
`scout_substitutes_exhausted` with `s.next` set to the existing scout deadline.
`think` waits until that wrap-safe deadline, then consumes a fresh rules decision.
This also avoids relying on the brain's older signed absolute deadline checks at
tick wrap. An accepted explicit skill clears the wait; camp and self-care retain
their existing tick paths.

Repeated cooldown notifications preserve the active window. Substitute failures
and idle passes never start a new window. Failure memory clears at expiry. Every
failed horizontal scout region retains its own full 1200-tick deferral, including
failures recorded later in the skill window. Routing and movement are unchanged.

Offline validation: `IndependentAutonomyScoutChopSpinTest` has 11 tests covering
missing/blocked wood, direct proposals, bounded alternatives, fixed deadlines,
expiry, integer wrap, region deferral, and production ASM wiring. Together with
the requested Y96, cliff/ridge, edge-standing, and skill-wiring suites, 52 tests
passed. The forced `coreChecks test` run passed all 391 tests, and `remapJar`
completed successfully. Detailed commands, output, counts, jar hash, and protected
file checks are in `codex_logs/t486u_chopspin_DONE.txt`. Live QA: **NOT RUN**.
