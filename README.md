# DavPets

<img src="assets/dav-pets-icon.webp" width="96" height="96" alt="DavPets icon">

Ten configurable Minecraft pets for Paper, with tier progression, passive buffs, skills, summons, physical pet eggs, and SQLite persistence.

[Download](https://github.com/simpolXD/Pets/releases/latest) · [Changelog](CHANGELOG.md) · [Configuration guide](docs/CONFIGURATION.md)

## Requirements

Java 25. The build targets Paper 26.1.2 build 74; DavPets 2.2.1 was server-tested on Paper 26.2 build 134. WorldGuard, WorldEdit, Oraxen, and PlaceholderAPI are optional integrations. Test the plugin on your exact server and plugin stack before deploying it.

## Install or upgrade

1. Stop Paper and back up the JAR and the entire `plugins/AbyssalDominionPets/` directory, including SQLite files. Replacing only the old JAR is not enough to roll back a database migration.
2. Install `DavPets-2.2.1.jar` in `plugins/`, keeping only one Pets JAR. Start Paper and run `/abyssalpets validate`.
3. Edit `config.yml`, `messages.yml`, and `pets/<id>.yml` under the existing data directory. Run the validation command again, then `/abyssalpets reload` to apply valid changes.

The **DavPets** display name and download filename are new. The Bukkit plugin name `AbyssalDominionPets`, data folder, permissions, and commands are unchanged.

## Play

- `/pets` opens your pet menu. Activate a pet there and read its lore for the actions that earn XP. Each pet can use different XP sources based on its YAML definition.
- `/pets eggs` opens the physical egg menu; redeem a signed egg by right-clicking it. `/pets claim` opens the delivery recovery inbox.
- Operators can use `/abyssalpets list`, `/abyssalpets validate`, and `/abyssalpets help` to inspect the roster and admin commands.
- Player permissions include `abyssalpets.use`, `abyssalpets.tiering.earn`, and the `abyssalpets.egg.*` permissions. Grant individual admin permissions rather than blanket access where possible.

Use `pets/<id>.yml` to adjust XP curves, skill chance, cooldown, and buff strength. Progress is stored in SQLite, not in a player YAML file. Back up before changing progression curves or switching versions.
