# Stage 1 Case 1 grounded contact recovery

Baseline: `621a6f4` on `dev/0.2.0-project-planner`. Input evidence:
`codex_logs/t497u_case1_621a6f4_footing_evidence.md` records a safe stand beside an
oak, six path expansions, zero harvested wood and `current_footing_retries_exhausted`.

The execution gate reused the three-corner landing test for an already grounded
actor. Vanilla collision can support an actor overhanging a block with fewer
corners. The live probe also selected only `floor(y - 0.001)`, although surface
contact accepted a height difference below 0.02. For example, feet at 71.005
sampled air at 71 instead of the supporting top at 71. Every failed current
support check discarded a ready plan and spent a route retry at the same pose.
Three retries then made this condition terminal. The supplied evidence does not
include the exact corner contacts or sub-block height at the failing ticks.

`SurvivalWalk` now checks actual AABB contact for an actor reporting on-ground,
including permission for all occupied feet/head columns and the supporting cell.
Live surface probes inspect the full existing 0.02 contact interval. Fluid,
falling-block and magma support filters remain in the live-world adapter.
Destinations and crossings still require three supported corners, alongside the
existing body clearance and authority checks.

A transient current-contact miss stops movement and retains the ready plan.
It does not spend path retries or renew the progress/deadline clocks. Persistent
loss of contact still ends through the 120-tick no-progress check or total walk
deadline. The live interaction arrival check runs before this wait, so a reachable
log can advance to the existing harvest checks immediately.

Eight new tests cover Case 1 coordinates and height offsets, edge/corner contact,
slabs/stairs, absent floors, vertical gaps, side-only contact, denied support/body
columns, a real async route followed by live contact checks, bounded waiting and
interaction dispatch. Existing resource, redemption and banking tests also pass.

Validation with the existing Java 17 installation:

```sh
./gradlew --no-daemon test --tests 'dev.societybots.fabric.SurvivalWalkFootingTest' --tests 'dev.societybots.fabric.SurvivalWalkGoalTest' --tests 'dev.societybots.fabric.SurvivalTreeApproachTest' --tests 'dev.societybots.fabric.SurvivalEngineWiringTest' --tests 'dev.societybots.survival.SurvivalEngineTest'
./gradlew --no-daemon --rerun-tasks coreChecks test
./gradlew --no-daemon remapJar
```

Focused tests: 39 passed. Full JUnit suite: 451 passed, zero failures/errors/skips;
coreChecks passed. remapJar passed. Execution logs, archived JUnit XML, source
scope hashes and artifact details use the `codex_logs/t497u_footing_fix_` prefix.
These are offline checks; the isolated Minecraft scene has not been rerun.
