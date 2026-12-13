# t504u: hostedTick must not cancel when foreman is present but not registered-ordinary

## Confirmed live failure (do not guess expiry)
- Project bfc6c14b expiresAtTick=4282539; settle-time world tick≈4250858 → NOT expired.
- Log: 15:03:32 WAITING_ESCROW_OR_PERMIT → Testhost join 15:05:00 → batch4probe/batch4buy join 15:05:20 → 15:05:21 SETTLED (cancelled settlement label).
- Foreman UUID f0ddcf6c-a79c-3744-9474-4833b584e57a IS roster bot batch4probe. Carpet /player spawn brings EntityPlayerMPFake with that UUID.
- Code path: BlueprintProjects.hostedTick cancels when `foreman!=null && !eligibleHostedContractor(...)`.
- eligibleHostedContractor requires SocietyBotsMod.isRegisteredOrdinary(foreman) (among other checks). A just-spawned / not-yet-stamped fake fails ordinary → cancel.
- Comment on activePermit: "Offline parties pause work". Owner path already ignores absent owners; non-ordinary foreman presence must PAUSE like offline, not cancel.
- Real eligibility loss of a registered-ordinary contractor (e.g. explicitBusy / lost independence+lord) may still cancel.

## Required product fix
File: src/main/java/dev/societybots/fabric/BlueprintProjects.java in hostedTick (~line 197).
Change cancel-on-ineligible-foreman so that:
- If foreman entity is null → no cancel (already).
- If foreman is present but NOT SocietyBotsMod.isRegisteredOrdinary(foreman) → do NOT cancel (treat as absent / waiting).
- If foreman IS registered ordinary and !eligibleHostedContractor(...) → keep cancelling (busy / not independent&lord etc.).

Add focused unit/bytecode or logic test covering: non-ordinary present foreman must not flip cancelled; ordinary ineligible still cancels. Prefer extending an existing Hosted* test without Minecraft server if possible (pure logic extract or package-visible helper). If a tiny package-private helper is needed to make the rule testable, keep it minimal.

## Constraints
- Branch stays on current HEAD (0d04a25...); do not touch main/origin/main (must remain 4c8b1d1).
- Do not change BankMod/ArcadeMod.
- Run focused tests then full unit suite; report counts.
- Commit with message like: fix(hosted): pause when foreman present but not ordinary
- Write markers:
  - /Users/guo/agent-tools/mc-t470u/MinecraftBotMod/t504u-hosted-foreman-pause.done
  - on failure: t504u-hosted-foreman-pause.blocked with reason
- Update CODEX_EXEC_NOTE.md briefly; no ephemeral; model gpt-5.3-codex or gpt-6.3-astra as available.

## Disclose
This is a product bug fix required before reopening hosted residence for 0.2.0 Stage 2-4 live checks.

