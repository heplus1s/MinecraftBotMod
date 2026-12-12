# t499u RegionalWorks dig footing fix — DONE

Implemented and offline-tested at 2026-12-12T13:15:14.402457+08:00 in `/Users/guo/agent-tools/mc-t470u/MinecraftBotMod`.
Branch: `dev/0.2.0-project-planner`. Base/HEAD: `f9719f51809dcb1326548a3ccab7b244ac69036e`. Changes are in the working tree.

## Files changed

- `src/main/java/dev/societybots/fabric/RegionalWorks.java`: both dig loops select a stand outside the target column. Bounded selection prefers horizontal face neighbors, then nearby alternatives, and checks loaded terrain, supporting footing, headroom, permission for foot/head/support cells, other entities, and raycast visibility within the existing 4.5-block reach. Denied candidates in `next()` continue scanning. `safeDig` is byte-for-byte unchanged from the base.
- `src/main/java/dev/societybots/militia/LightUnitEntity.java`: add `engineeringApproachFooting` for precise excavation arrival. Distant travel keeps the existing segmented approach; nearby travel uses the checked walking graph, path budget, permissions and path validation. Final alignment stays within the checked standable cell. This moves a worker off its dig support even within the usual three-block interaction radius.
- `src/main/java/dev/societybots/fabric/WorkWalk.java`: allow a smaller exact-point arrival radius for bot excavation. The dig path uses 0.18 blocks horizontally; its final step and single-node alignment use the same tolerance, keeping the worker's body clear of the target column.
- `src/test/java/dev/societybots/fabric/RegionalDigFootingTest.java`: six offline regressions for stance choice, neighbor preference, rejected footing, arrival clearance, denied-candidate control flow and production wiring/safety gates.
- `src/test/java/dev/societybots/fabric/BlueprintSegmentApproachTest.java`: four additional regressions execute compiled production footing movement with offline terrain/motion fixtures: leaving the dig column, edge alignment, unsafe footing rejection and distant segmentation.

Execution history: this note, `CODEX_EXEC_NOTE.md`, `CODEX_GUI_t499u_dig_footing_fix.md`, and `codex_logs/t499u_dig_footing_fix/`.

## Validation

- Fresh Java 17 compilation of all main/test sources using cached dependencies: PASS (`--release 17 -proc:none`).
- Focused JUnit: **45/45 PASS**; full offline JUnit: **713/713 PASS**; zero failures, skips or aborted tests in these final runs.
- `coreChecks`: PASS. `git diff --check`: PASS. Original `safeDig` source verified identical.
- Gradle attempt failed before compilation because the sandbox denied its global cache lock. The elevation attempt returned `approval request failed`. Direct Java/JUnit validation does not verify Loom remapping or annotation processing.
- BankMod and ArcadeMod were untouched. Main/origin-main remain `4c8b1d1059cb167ce2c02becb47509d36105da6c`. No checkout, commit, push, deployment or live-world mutation occurred.

Exact compiler/runtime arguments, test summaries, raw logs, complete source/test patch and hashes are in `codex_logs/t499u_dig_footing_fix/`. `offline_checks.py` reproduces fresh compilation and checks using the existing cached dependencies. The fixture evidence is offline; it is not a new live excavation result.

## Build remapped JAR and resume

From the project root in a normal terminal or GUI session with Gradle cache access:

```sh
JAVA_HOME=/tmp/t470u-java17/jdk-17.0.21.1+2/Contents/Home ./gradlew --offline --no-daemon test coreChecks remapJar
```

Expected remapped output: `build/libs/societybots-0.2.0.jar`. Java 17 and the existing cached Gradle/Loom dependencies are required. The existing remapped-JAR task also checks that external NBT structures are not packaged.

**GUI resume needed:** build the remapped JAR, load the rebuilt mod in the iso environment, then resume the surveyed excavation and verify unaided movement onto adjacent footing, decreasing dirt cells and real cargo. No new JAR was built here; existing JARs still represent the prior build. Live behavior remains to be verified after rebuilding.
