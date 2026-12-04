# Pets

Config-driven Tier progression, skills, and multiple active pets for Paper.

## Overview

Pets is a Paper plugin with ten bundled pet definitions, multiple active pets,
configurable Tier progression and skills, and persistent SQLite storage. This
release is built against Paper 26.1.2 build 74 (minimum descriptor API 26.1)
and requires Java 25.

## Build

Requires JDK 25 and Maven 3.9+.

```bash
mvn clean package
```

The compiled JAR is produced at:

```
target/Pets-2.1.1.jar
```

## Running

1. Place `Pets-2.1.1.jar` in your Paper server's `plugins/` folder.
2. Start the server. The plugin will generate `config.yml` and `messages.yml`
   on first run if they are absent.
3. Reload with `/abyssalpets reload` (operator permission) or restart the server.

## Commands

| Command | Aliases | Description |
|---|---|---|
| `/pets` | `petmenu` | Open the pet menu. |
| `/abyssalpets` | `apets`, `adpets` | Administration command. |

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
`<server-data>/plugins/Pets/pets.db`. See `docs/STORAGE.md` for
the schema, locking, and migration behaviour.

## Upgrading an earlier installation

1. Stop the server. Back up the entire previous Pets data directory and the old JAR. Preserve all files, including SQLite/WAL files and the signing key.
2. Remove the old JAR from `plugins/`. If the previous data directory is not named `Pets`, rename that whole directory to `plugins/Pets`. Do not merge folders or replace an existing destination. If both paths exist, stop and identify which has the authoritative data before proceeding.
3. Install the new JAR and start. Confirm the plugin loads and existing profiles and eggs are present before removing the backup. The plugin refuses to initialize while the old data path is still present, to avoid silently opening an empty database.

Historical item keys, egg signatures, permission nodes, and command aliases remain compatible. Prior non-SQLite storage still requires the existing offline migration procedure in [the storage guide](docs/STORAGE.md).

Download the binary from the [Pets 2.1.1 release](https://github.com/simpolXD/Pets/releases/tag/v2.1.1).

## Tests

```bash
mvn test
```

Release build: 72 tests, 0 failures, 0 errors.

## License

*See `RECOVERY.md` / parent project metadata for original licensing.*
