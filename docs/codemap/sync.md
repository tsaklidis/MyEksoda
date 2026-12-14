# Household sync

Where the sync code is and the rules a change must keep. Index: `OVERVIEW.md`. The design
(pairing, protocol, merge rules, what is not built yet) is `docs/design/household-sync.md`.

## Repository and screen

- `SyncRepository`: the on/off flag in DataStore (off by default; turning it on makes the
  household key), paired phones, the paged history, the last successful sync for the Settings
  row, `pairingCode`, `join`, `leave`. It reaches the runtime through `SyncControl`.
- feature:household `sync/`: the Sync screen, opened from Settings only.

## Merge (pure, core:engine `sync/`)

- `SyncSchema.TABLES`: per synced table, its unique keys, foreign keys with their `ON DELETE`,
  and local columns (such as `receipt.source_url`). Parents first, in the same order as
  `BackupArchive.TABLES` (a test checks).
- `Snapshot` / `SnapshotCodec`: gzip JSON lines, values as stored.
- `SyncMerge.merge(local, remote)`: the same result whichever phone merges; copies of one thing
  under two ids become the smaller id; the later `updated_at` wins; tombstones by id or natural
  key.
- core:data `sync/SnapshotStore` reads the snapshot and applies a `MergeResult`; `SyncMerger`
  runs both under `WriteCoordinator`.
- **Shape:** phones sync when their `SyncSchema.SHAPE` is equal (the database version in which a
  synced column last changed), not their database version, so local columns can be added freely.
  core:data `SyncShapeTest` compares each synced table with the exported schema of SHAPE and
  fails until SHAPE is raised. A schema change to a synced table, or a `TableSpec` change, raises
  SHAPE.

## Pairing

- The household key (`HouseholdKey`, 32 bytes) is held by core:data `sync/SyncDevice`
  (`KeystoreSyncDevice`: its own Keystore alias in `noBackupFilesDir`, next to the device id).
- The QR text is core:engine `PairingCode`; feature:household draws it with zxing core
  (`HouseholdCodeDialog`, a secure window) and reads it with zxing-cpp (`JoinScanner`).
- The code holds the key: never in saved state, a destination, a log or `toString()`.

## Connection

- core:engine `SyncSession` is the protocol (hellos sealed with the household key, then a
  per-session key; the client sends its snapshot, the server merges and answers) over `Frames`.
  `LocalNetwork.isLocal` is the address rule (private addresses only).
- core:data `sync/SyncRunner` runs one session at a time over TCP and writes the history and
  paired phones. `SyncDiscovery` (behind `PeerDiscovery`) is NSD (`_eksoda._tcp`).
- `SyncRuntime` (started by `EksodaApplication`) listens and discovers only while the app is in
  the foreground, sync is on and a key is held (`SyncDevice.keyVersion`). A sync already running
  answers `busy`; nothing a session throws escapes (`internal`); history entries always finish.

## VAT repair

`sync/MerchantVatRepair` runs at every start, after every sync merge and after every restore,
in its own transaction. It moves receipts the first Entersoft parser (`entersoft/1`) saved under
a wrong merchant VAT, only with that parser's receipts as evidence. The rule and its query
(`NEEDS_REPAIR_SQL`) are core:engine `sync/VatRepair`; `VatRepair.patch` gives rows just newer
than the stored copy, merged with `SyncMerge`, so every phone converges.
