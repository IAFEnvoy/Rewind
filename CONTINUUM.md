# Rewind: Continuum · NeoForge 26.1.2

Independent GPL-3.0 fork of [Rewind by MerrySnow](https://github.com/MerrySnow404/Rewind). This distribution changes the NeoForge 26.1.2 target only; other upstream targets are not supported or tested here. Source and license remain available in this repository.

- Keeps mod ID `rewind` and Java package `cc.sighs.rewind`. Replace upstream Rewind; do not install both. The client needs ApricityUI 1.3.3-fix.1 or newer. A headless server does not require AUI.
- Fixes [#1](https://github.com/MerrySnow404/Rewind/issues/1) (nested clipping/scroll) and [#2](https://github.com/MerrySnow404/Rewind/issues/2) (vanilla footer resize). Close-and-reopen is the default. Raw in-place rollback is not available on LAN or dedicated servers.
- Every connected or offline player and every dimension belongs to the same world snapshot. Protected directories include `voxy` and `rbcc_preserved`. Real permissions, bans, backups and the server launcher must live outside the world. This mod does not implement votes, progression, retained-item delivery or player admission policy.

## Integration

Use `RewindApi.describe` for `snapshotId` and `parentSnapshotId`; slot names are not immutable. `RewindApi.inspect` checks the manifest and payload layout and returns file paths, including dimension/`SavedData` paths; this is not NBT validation and does not hash every block in advance. `RewindApi.isOnCurrentBranch` uses immutable lineage links; overwriting/deleting a slot does not archive its payload. Older slots derive IDs from slot and timestamp; historic ancestry absent from old indexes is not inferred.

`RewindApi.createCheckpoint(server, slot, source, attributes)` accepts up to 64 namespaced keys (`modid:key`, max 128 characters) with string values (max 1024 characters). `SnapshotMeta.attributes` is read-only. `RollbackFinishedEvent` reports terminal state on the completing thread; a separate offline JVM has no event bus, so monitor its process result and ticket as well.

1. Perform votes and settlement in the host mod. On the old server thread, use `ServerRollback.shutdown(server, slot, expectedId, source, initiator)` for the managed dedicated server; a LAN host coordinator calls `CheckpointController.requestLanRestore` on the client thread after approval. LAN reopens its previous port and settings after the host returns. Guest reconnection is manual. Default LAN F8 remains disabled.
2. `RollbackPrepareEvent` is a cancellable validation event. The legacy `RollbackStartEvent` veto runs before `RollbackCaptureEvent`. Only capture in `RollbackCaptureEvent`, on the old server thread while players can still be queried; stage the result by `operation.id`, and throw to refuse shutdown. Capture is not a receipt or an instruction to debit items. Use the same ID to inspect `RollbackOperation.current` / `last` and handle failures. Capture listeners should not destroy old-world inventory.
3. `RollbackReadyEvent` fires on the new server thread with worlds accessible, before normal ticking. It does not imply player login, complete application of mod data or retained-item delivery. Server-side integrations are responsible for synchronous validation and admission requirements; a Ready listener that rejects the load should fail closed. Legacy `RollbackEndEvent` denotes file completion in the integrated path, not Ready; an external worker has no NeoForge event bus. The file-only repair API does not emit Ready.
4. Callers must use the public API, not `CheckpointWriter` or `SnapshotStore` directly. All writers using these APIs share a per-world lease. A persistent handoff blocks writes across processes. `mayHaveChangedFiles` is conservative; never retry blindly against partially restored files.

## Dedicated server supervisor

Extract the supervisor ZIP outside `mods` and put only the mod JAR in `mods`. Generate the dedicated server normally and start it once to create the intended world. Then stop that server and run the supervisor from the server working directory using Java 25 (Windows PowerShell example):

```powershell
$cp = ((Get-ChildItem .\supervisor\*.jar).FullName -join ';')
java -cp $cp cc.sighs.rewind.supervisor.Supervisor .\world .\rewind-backups java '@user_jvm_args.txt' '@libraries/net/neoforged/neoforge/26.1.2.130/win_args.txt' nogui
```

Use the actual server argument files on your installation. The child must be the foreground server process and return its JVM exit code. Do not layer an automatic panel restart over this process. `/rewind snapshot quick` saves the entire world, and `/rewind restore quick` is an explicit administrator action on a managed server; integration mods can veto it and require an approved proposal. The supervisor waits for clean exit, checks the Minecraft world lock, copies an operation-before backup, restores, and reopens the server. Reconnect only after the replacement instance is ready. There is no automatic reconnect protocol in this release.

A nonzero exit, interrupted ticket or failed restore stops the supervisor; never delete a ticket just to make a possibly incomplete world boot. Inspect the ticket and logs, preserve the affected world, and restore the complete operation-before backup into a separate directory to verify it before replacing the active world. Keep your own independent server backups. The supervisor takes full copies; provision sufficient disk space and manage retention.

## Build and test

Run `./gradlew.bat build :common:test` from `targets/neoforge-26.1`. The build resolves the pinned AUI artifact; for offline runs, `AUI` may point to the exact local JAR. The output is under `build/libs` and `build/distributions`. Only NeoForge 26.1.2.130 / Minecraft 26.1.2 / Java 25 is validated by this fork.
