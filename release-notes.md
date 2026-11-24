# Release Notes — AbyssalDominionPets 2.0.0

## Build & Verification
- **Java:** JDK 25 (release 25, class-file major 69)
- **Paper API:** `26.2.build.135-stable`
- **Tests:** 70 executed, 0 failures, 0 errors
- **Source:** 55 main-class Java files; 55 unique top-level classes
- **Pet definitions:** 10 canonical bundled YAMLs (shadowfang, netherclaw, azrath, vorthak, drakon, fenrir, ragnarok, zephyros, nocturn, valdris) plus `_example.yml` legacy sample

## Implementation
- **Metrics tier transition:** canonical tier (1..1000) with legacy `level` aliases
- **Data storage:** authoritative SQLite with versioned schema (`schema-version: 2`), FULL synchronous WAL, ordered async IO, immutable profiles, revision-aware acknowledgements, recovery YAML exports
- **Transaction semantics:** per-owner `TransactionGuard` (locked token, rejects concurrent `begin`, symmetric `finish`)
- **Egg security:** signed egg serials, ledger-backed withdrawal/redemption escrow, durable delivery inbox, signed transfer payloads
- **Formula engine:** bounded arithmetic AST (no script engine); `%tier%` / deprecated `%level%` aliases; unknown variables and non-finite results rejected
- **Progression policy:** global on/off, permission, world, game-mode, and preference gates; all XP paths routed through policy
- **Mechanics:** Azrath resurrection (300s cooldown), Fenrir summons, Zephyros temporary flight, Drakon multi-target AoE
- **Commands:** `/pets` (`/petmenu`), `/abyssalpets` (`/apets`, `/adpets`, `/abyssaldominionpets`) with reload, give, take, xp, egg, activate, deactivate, list, slots, validate, version, plus tiering/egg-admin surfaces
- **Migration tooling:** `tools/migrate.py` (stopped-server, dry-run-first, explicit `--apply`, backups, idempotent journal, schema2 SQLite profiles, transactional import) and `tools/tests/test_migrate.py`

## Security notes
- Signing key length 32 bytes; domain `AbyssalDominionPets:egg:2\0`; key must survive backup/rollback; missing key with existing eggs fails closed
- Egg transfer payload is a bounded canonical binary; cooldowns max 1024, claims max 4096, keys bounded
- Configuration candidates validate completely before installation; malformed/unknown conditions fail closed, including under negation
- SQLite uses FULL synchronous WAL; withdrawal/profile state commits atomically before item delivery
- Player data failures are fail-closed (no silent conversion from legacy `playerdata` without explicit migration)

## Unverified items (no final production-readiness claim)
- Live server smoke loopback not executed end-to-end with this exact build (isolated harness is plan/prepare-only)
- Full end-to-end migration with the original 1.2.0 JAR and a real `schema2` export not executed
- Exact runtime behaviour of all mechanics against Paper 26.2 in a live world has not been observed
- No guarantee of bug-freeness or absence of exploitable behaviour
