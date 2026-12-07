# Changelog

## 2.2.3

### Fixed
- **Ragnarok — Thunder:** A successful Thunder trigger now shows lightning even if the triggering hit kills the target. The bolt is visual only; the damage bonus stays in the triggering hit, with armor and protection rules intact. Chance and cooldown are unchanged.
- **Azrath — Last Covenant:** Fixed the physical-egg guard blocking Azrath's own resurrection. Signed pet eggs still cannot act as totems.

### Upgrade
- `/davpets` and `/davpetsadmin` are the primary commands. Existing aliases, permissions, data folder, and egg identities still work.
- Targets Paper 26.1.2; this release was runtime-tested on **Paper 26.2 build 134 / Java 25**.
- No database schema change. Stop the server, back up the existing JAR and `plugins/AbyssalDominionPets/`, replace the old JAR, then start and run `/davpetsadmin validate`.

## 2.2.2

- Added /davpets and /davpetsadmin as the primary commands. Old aliases, permissions, PlaceholderAPI identifiers, and saved pet and egg identities still work.
- Updated the public version output, menu titles, command help and chat prefix. Exact old stock YAML settings refresh during loading; customized values and files are preserved.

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
