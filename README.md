# AbyssalDominionPets

Config-driven tier progression and multiple active pets for Paper 26.2.

## Overview

AbyssalDominionPets is a Paper plugin that gives players configurable pets with
tiered progression, skills, guardians, and persistent data storage. It is built
for Paper 26.2 (API `26.2.build.135-stable`) and targets Java 25.

## Build

Requires JDK 25 and Maven 3.9+.

```bash
mvn clean package
```

The compiled JAR is produced at:

```
target/AbyssalDominionPets-2.0.0.jar
```

## Running

1. Place `AbyssalDominionPets-2.0.0.jar` in your Paper server's `plugins/` folder.
2. Start the server. The plugin will generate `config.yml` and `messages.yml`
   on first run if they are absent.
3. Reload with `/abyssalpets reload` (operator permission) or restart the server.

## Commands

| Command | Aliases | Description |
|---|---|---|
| `/pets` | `petmenu` | Open the pet menu. |
| `/abyssalpets` | `apets`, `adpets`, `abyssaldominionpets` | Administration command. |

Administration subcommands: `reload`, `give`, `take`, `xp`, `egg`, `activate`,
`deactivate`, `list`, `slots`, `validate`, `version`, plus tiering and egg-admin
surfaces described in `docs/STORAGE.md`.

## Permissions

- `abyssalpets.use` — open the pet menu (default: true)
- `abyssalpets.admin` — all admin subcommands (default: op)
- `abyssalpets.tiering.earn` — automatic pet XP and Tier advancement (default: true)
- `abyssalpets.tiering.toggle` — change saved Tier progression preference (default: false)
- `abyssalpets.skill.use` — eligible manual pet skills (default: true)
- `abyssalpets.flight` — temporary flight (Zephyros) (default: false)
- `abyssalpets.admin.legacy-eggs` — legacy egg administration (default: op, not inherited)

## Data Storage

All player data is stored in an authoritative SQLite database at
`<server-data>/plugins/AbyssalDominionPets/pets.db`. See `docs/STORAGE.md` for
the schema, locking, and migration behaviour.

## Tests

```bash
mvn test
```

Target: 70 tests, 0 failures, 0 errors.

## License

*See `RECOVERY.md` / parent project metadata for original licensing.*
