# Stage 1 Case 1 tree approach and first-cut progress

Input: `codex_logs/t497u_case1_85a4a2d_evidence.md`, baseline `85a4a2d` on `dev/0.2.0-project-planner`. The supplied live run reached two path expansions but harvested no wood and ended with `target_failed_or_changed`.

The code had several connected failure paths:

- Tree order always selected the highest surveyed log, even when lower logs were already reachable. Nearby interaction goals only considered the target's four adjacent columns at target Y ±1. A tall crown could therefore select unsupported air instead of a ground stance within eye reach.
- A completed plan with zero edges was treated as failure, including a successful search whose goal was the bot's current cell. The entity can still need to move toward that cell's center to gain line of sight.
- A transient footing/clearance mismatch immediately returned BLOCKED. Autonomy treated every blocked tree approach as failure of the whole target/tree and ended the skill.
- The harvest progress watcher inherited the time since the previous stop/resume. REST and travel could consume the entire ten-tick dig window before the first cut. Two added tests fail against the original watcher on the first dig call.

`SurvivalWalk` now includes ground stances near the bot's height and cardinal stances up to three blocks from the log, bounded by the snapshot window and the same four-block eye reach used by live interaction. Existing body, raycast, permission and support checks select the actual goal. Successful same-cell plans enter a live-checked centering phase. Transient path/footing/clearance failures stop the motor, wait five ticks and resnapshot, with at most three retries between completed steps. The existing no-progress and total deadlines still bound recovery; denied permissions remain terminal. Terminal movement reasons are retained for diagnostics.

`IndependentAutonomy` prefers reachable surveyed logs, keeping higher reachable cuts first; otherwise it approaches the lowest pending trunk. A failed approach records that log and retains the other surveyed logs. Only exhaustion of those alternatives ends the tree attempt. Harvest success still requires actual collected inventory, and live ownership, block identity and vanilla break checks remain in place. `continueTree` owns the route directly; tree surveying no longer creates and stops a separate admission route. `ProgressWatch` starts its dig clock on entry into digging, including after a long rest or approach.

Regression coverage uses the real asynchronous gateway, snapshot support, production stance and log selection, same-cell search results, bounded recovery, denied floors, and phase timing. A combined offline oak fixture walks a real planned path and accumulates three simulated hand-cut progress sequences. These are unit fixtures, not Minecraft harvest measurements. Adapter checks cover the wiring to alternatives and the retained live permission/break gates.

Validation commands (Java 17 at `/tmp/t470u-java17/jdk-17.0.21.1+2/Contents/Home`):

```sh
./gradlew --no-daemon --rerun-tasks coreChecks test
./gradlew --no-daemon remapJar
```

Counts, exit status, commit and artifact are recorded in `codex_logs/t497u_chop_fix_DONE.txt` and the accompanying logs. Runtime verification of the supplied isolated Case 1 scene remains a separate live QA step.
