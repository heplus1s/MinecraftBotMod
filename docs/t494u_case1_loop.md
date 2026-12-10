# Case1 post-cooldown scout / wood loop

The supplied b1d0a53 live evidence places the resident near `(198.5,89,163)`.
Exploring toward `(198,85,147)` fails, local wood returns `MISSING natural_tree`,
and exhausted substitutes wait 1200 ticks. Previously, skill cooldown expiry
cleared both the local failure memory and the target's horizontal deferral.
The next `scout_retry` could therefore repeat the same explore / wood sequence.

`IndependentAutonomyScout` now keeps local substitute failures for a separate,
fixed 12000-tick lifetime starting at the first terminal local failure. A change
of height or a short ridge recovery preserves that memory. Horizontal displacement
of at least 16 blocks from the first local failure clears it early. Production
records the bot's actual position before route failure, skill completion,
automatic admission, and the idle retry gate; candidate selection also observes
its start position.

When local substitutes exhaust, active failed disks and any cache-overflow hold
are extended through the locale deadline. New failed candidates inherit that hold.
Deadline updates retain the longer remaining lifetime using wrap-safe subtraction.
Each disk still has radius 8 in X/Z, independent of target height, and the cache
remains bounded at 64 entries. Without exhaustion, ordinary region deferrals
retain their existing 1200-tick lifetime. Moving out of the locale clears local
skill suppression while preserving the deferred routes.

The fixed skill cooldown still controls when another scout attempt may start.
At expiry, an automatic proposal for a remembered failed local skill becomes
`EXPLORE_WILDERNESS`. During cooldown, the existing eligible wood / craft / mine
substitutes are tried once each; exhaustion publishes the existing retry deadline.
Idle passes and repeated cooldown notifications do not slide that deadline.

After exhaustion, while the latest failed target remains deferred, `choose()`
tries the opposite sector, its adjacent sectors, then the remaining side sectors.
It excludes the failed sector and checks every candidate against all deferred
disks. The existing 16/8/4/2/1 radii, height candidates, endpoint gates, and real
route preparation remain in use, allowing a short exit in another sector when
the opposite route is unavailable. Explicit skill authority and the camp /
self-care paths retain their existing gates.

Offline regression coverage includes the actual `SurvivalBrain.rules` retry,
direct automatic wood proposals, five successive 60-second retries without
displacement, all-height disk retention, a failed sector beyond its disk,
rejected opposite routes followed by short exits, fixed locale expiry, integer
tick wrap, displacement reset, later local failures, cache overflow, and
production bytecode wiring. The original ChopSpin expiry assertions now require
persistent failures. The Y96, cliff/ridge, edge-standing, and skill-wiring suites
remain included in validation.

With the specified Java 17, forced `./gradlew --no-daemon --rerun-tasks coreChecks test`
passed coreChecks and all 405 JUnit tests (0 failures/errors/skips). The six focused
suites account for 66 tests, including 13 new Case1 loop tests and one new
production wiring test. `./gradlew --no-daemon remapJar` also passed. All nine
files in `codex_logs/t486u_chopspin_protected.json` remain byte-identical.

The initial three post-cooldown regression tests all failed against b1d0a53 before
the production changes. Command results, final test counts, JAR hash, protected
file checks, session ID, and remote ref verification are recorded in
`codex_logs/t494u_case1_DONE.txt`. Live QA: **NOT RUN**.
