# Changelog

## 2.2.1

- Added YAML selection for Nocturn's Cripple debuffs and kept the skill lore in sync with the configured set. The default remains all three debuffs.
- Azrath now honors a configured rescue chance. The default remains 100%, with the existing 300-second minimum cooldown.
- Added a path-by-path configuration guide. No new database migration from 2.2.0.
- Public-facing name is now DavPets; existing plugin IDs, commands, permissions, and player data remain unchanged.
- Verified 92 JVM tests and existing Paper 26.2 build 134 startup and configuration-validation checks. Hosted multiplayer egg trading is not a separate compatibility claim.

## 2.2.0

- Added shared Tier 1–60 scaling for pet skills and passive effects.
- Added signed physical egg flows, a conversion menu, and pending claim recovery.
- Introduced SQLite schema v3 and updated Fenrir's summon target and protection rules.

## 2.1.1

- Built against Paper 26.1.2 build 74 using Java 25.
