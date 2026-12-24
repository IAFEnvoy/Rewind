# Rewind: Continuum · NeoForge 26.1.2

Independent GPL-3.0 fork of [Rewind by MerrySnow](https://github.com/MerrySnow404/Rewind). This distribution changes the NeoForge 26.1.2 target only; other upstream targets are not supported or tested here. Source and license remain available in this repository.

- Keeps mod ID `rewind` and Java package `cc.sighs.rewind`. Replace upstream Rewind; do not install both. The client needs ApricityUI 1.3.3-fix.1 or newer. A headless server does not require AUI.
- Fixes [#1](https://github.com/MerrySnow404/Rewind/issues/1) (nested clipping/scroll) and [#2](https://github.com/MerrySnow404/Rewind/issues/2) (vanilla footer resize). Close-and-reopen is the default. Raw in-place rollback is not available on LAN or dedicated servers.
- Every connected or offline player and every dimension belongs to the same world snapshot. Protected directories include `voxy` and `rbcc_preserved`. Real permissions, bans, backups and the server launcher must live outside the world. This mod does not implement votes, progression, retained-item delivery or player admission policy.

## Integration

Use `RewindApi.describe` for `snapshotId` and `parentSnapshotId`; slot names are not immutable. `RewindApi.inspect` checks the manifest and payload layout and returns file paths, including dimension/`SavedData` paths; this is not NBT validation and does not hash every block in advance. `RewindApi.isOnCurrentBranch` uses immutable lineage links; overwriting/deleting a slot does not archive its payload. Older slots derive IDs from slot and timestamp; historic ancestry absent from old indexes is not inferred.

`RewindApi.createCheckpoint(server, slot, source, attributes)` accepts up to 64 namespaced keys (`modid:key`, max 128 characters) with string values (max 1024 characters). `SnapshotMeta.attributes` is read-only. `RollbackFinishedEvent` reports terminal state on the completing thread; startup failures are also recorded in the server log.

1. Perform votes and settlement in the host mod. On the old server thread, use `ServerRollback.shutdown(server, slot, expectedId, source, initiator)` for the dedicated server; a LAN host coordinator calls `CheckpointController.requestLanRestore` on the client thread after approval. LAN reopens its previous port and settings after the host returns. Guest reconnection is manual. Default LAN F8 remains disabled.
2. `RollbackPrepareEvent` is a cancellable validation event. The legacy `RollbackStartEvent` veto runs before `RollbackCaptureEvent`. Only capture in `RollbackCaptureEvent`, on the old server thread while players can still be queried; stage the result by `operation.id`, and throw to refuse shutdown. Capture is not a receipt or an instruction to debit items. Use the same ID to inspect `RollbackOperation.current` / `last` and handle failures. Capture listeners should not destroy old-world inventory.
3. `RollbackReadyEvent` fires on the new server thread with worlds accessible, before normal ticking. It does not imply player login, complete application of mod data or retained-item delivery. Server-side integrations are responsible for synchronous validation and admission requirements; a Ready listener that rejects the load should fail closed. Legacy `RollbackEndEvent` denotes file completion only, not Ready. On dedicated startup it can run before a MinecraftServer exists. The file-only repair API does not emit Ready.
4. Callers must use the public API, not `CheckpointWriter` or `SnapshotStore` directly. All writers using these APIs share a per-world lease. A persistent handoff blocks writes across processes. `mayHaveChangedFiles` is conservative; never retry blindly against partially restored files.

## Dedicated server: restore on next start

Install the mod JAR and keep your usual start command. No separate process, launcher or environment variable is required. `/rewind snapshot quick` creates a world checkpoint. `/rewind restore quick` requests a whole-world rollback and gracefully stops the server after writing `rewind_snapshots/operation.properties`. Only rollback shutdowns change the disconnect reason. A normal stop does not schedule a restore.

Start the server again manually, or configure the existing panel or service to restart after a **clean exit**. Rewind does not start a JVM. On the next boot, after vanilla acquires the world lock and before reading `level.dat`, Rewind backs up the world to a sibling `<world>-rewind-backups/<operation UUID>/`, restores the pinned snapshot, and persists `REOPENING`. The ticket is removed after the new server's Ready callbacks succeed. Players reconnect manually.

Allow space for a full backup and keep independent backups. If backup or restore was interrupted, startup refuses to overwrite the existing backup. Preserve the affected world and ticket, inspect the logs, and verify the complete backup before manual recovery. If only startup after the copy failed, the next boot resumes `REOPENING` without repeating the copy. Do not rename the world while a ticket is pending.

## Build and test

Run `./gradlew.bat build :common:test` from `targets/neoforge-26.1`. The build resolves the pinned AUI artifact; for offline runs, `AUI` may point to the exact local JAR. The output is under `build/libs`. Only NeoForge 26.1.2.130 / Minecraft 26.1.2 / Java 25 is validated by this fork.
