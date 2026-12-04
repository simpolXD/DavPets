# Pets 2.1.1

- Java 25, compiled against the Paper 26.1.2 build 74 API. The plugin descriptor requires Paper 26.1 or newer.
- This update keeps the ten configurable pets, multiple active slots, attack-triggered skills, and SQLite data schema.
- Fixes older supported Paper startup and adjusts compatibility for checking entity invulnerability.
- Public plugin name and download are **Pets**. Historical item keys, egg signatures, and permissions are unchanged.
- Existing data: follow the [offline upgrade instructions](README.md#upgrading-an-earlier-installation) before starting this release.

## Verification

72 automated tests passed. Isolated startup and reload checks passed on Paper 26.1.2 build 74 and Paper 26.2 build 134. The Paper 26.2 fixture also confirmed that startup leaves the old database untouched when the offline directory move has not been performed, and boots successfully after the move.
