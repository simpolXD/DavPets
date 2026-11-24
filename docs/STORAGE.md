# Storage, egg transactions, and recovery

2.0.0 uses `pets.db` (SQLite schema 2) as the authoritative store. Ownership and the transfer ledger must commit in a single transaction; independent per-player YAML files cannot provide that guarantee. Human-readable versioned YAML is stored inside profile rows and exported asynchronously to `exports/<uuid>.yml`. Exports are **not** read back as authoritative state. Existing `playerdata/` is imported by the stopped-server migration tool, never rewritten automatically on login.

## Durability and concurrency

The plugin owns a single ordered IO executor and uses SQLite WAL with `synchronous=FULL`. Bukkit inventory, entity and player mutations stay on the Paper main thread. Saves contain detached serialized snapshots. A lower revision cannot overwrite a committed higher revision. Corrupt/missing schemas cause an unavailable profile, not a new blank profile. A failed save retains dirty state and freezes the affected profile.

`session-open: true` is committed before a profile becomes available. Clean logout/shutdown saves cooldowns and closes this fence. An interrupted session conservatively reapplies full configured cooldowns (at least 300 seconds for resurrection) after restart. This can penalize a player whose server crashed without using a skill, but prevents a crash immediately after a successful rescue from granting another rescue. Within a running session, elapsed time is measured with `System.nanoTime`, anchored to epoch time for persistence, rather than decrementing a tick counter.

Do not run two copies of the plugin or the migrator over the same data folder. Runtime holds a POSIX file lock on `.pets-runtime.lock`.

## Eggs

New eggs carry schema 2, a canonical bounded binary payload, HMAC-SHA256, a random serial, the species, Tier, finite XP, instance UUID, transferable cooldown expiries and milestone claims. Legacy PDC names remain present for compatibility but **never authorize redemption**. Display names and lore are cosmetic. The ledger's exact payload and `ISSUED` state are required in addition to a valid signature.

`egg-signing.key` is a separate 32-byte secret file (owner read/write on POSIX). Never post it in chat or logs. Back it up with the database. If eggs exist and the key is missing, startup refuses to generate a replacement.

Withdrawal commits removal of ownership/Tier fee and a `PENDING_DELIVERY` serial together. A full inventory refuses before mutation. A later delivery failure retains that same serial in the inbox; no world drop fallback exists. `/pets claim` retries delivery. Native Bukkit `Player.saveData()` is invoked on the main thread before acknowledging inventory delivery in SQLite. This is a native persistence boundary and can cause a disk stall; plugin database and YAML IO otherwise remain off-thread. Measure this on the deployment storage.

Redemption first durably reserves the exact serial as `REDEEMING`, then rechecks the exact held item and player state on the main thread. The item enters escrow, and ownership plus `REDEEMED` commit together. Inventory manipulation is blocked while a transaction is pending. A crash while reserved returns the **same serial** to the original claimant's delivery inbox. A crash before delivery acknowledgement can leave two physical copies of the same serial; the registry permits only one successful adoption. This is intentional duplicate-safe recovery, not a claim that Bukkit inventory and SQLite form one distributed transaction.

Never delete spent ledger rows to save space: that would make old copied eggs usable again.

## Reward claims

Milestones travel with pet instances. Tier-down and re-tier cannot repeat them. The database also records instance/Tier claims before dispatching configured rewards. Console commands are **at-most-once**, not exactly-once: Bukkit cannot atomically execute an arbitrary external economy command and commit this plugin's SQLite transaction. A crash after committing the claim but before dispatch can omit that reward; it is not replayed automatically. Administrators must reconcile the log with the external economy before manual compensation.

## Backups

For authoritative backups stop the server cleanly and preserve `pets.db`, any `pets.db-wal`/`pets.db-shm`, `egg-signing.key`, configuration, definitions, and matching JAR. Do not copy only an arbitrary live SQLite main file and discard its WAL. Never apply the old JAR to the new schema. Rollback must restore the entire matching pre-migration snapshot, and reverting after new trades/rewards requires explicit reconciliation to prevent duplicated ownership or external rewards.

## Legacy conversion

Unsigned legacy eggs remain unverifiable and are rejected without consumption. Conversion requires the explicit `abyssalpets.admin.legacy-eggs` permission, one held unsigned egg, and the original matching `legacy-definitions/<old-id>.yml` from the offline migration. It preserves numeric Tier and normalized XP progress, marks existing milestones claimed, applies a conservative resurrection transfer fence, issues a fresh signed serial, and logs the actor, recipient and IDs. Already-cloned unsigned eggs cannot be distinguished, even by an administrator. Use conversion only after a manual provenance audit; it is not an automatic trust upgrade.
