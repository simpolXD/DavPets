# Pets administrator configuration

Edit `plugins/AbyssalDominionPets/config.yml` for server-wide settings and
`plugins/AbyssalDominionPets/pets/<id>.yml` for one pet. There is **no** single
`pets.yml`: e.g. Fenrir is in `pets/fenrir.yml` and Azrath in `pets/azrath.yml`.
Edit `messages.yml` for text. Shipped defaults are copied only for missing
files; an upgrade does not overwrite existing definitions.

| What to adjust | YAML keys |
| --- | --- |
| XP sources / rate | Per pet: `xp-gain-methods` entries (`id`, `multiplier`, `conditions`); global: `tiering.*`, `anti-farming.*`, `disabled-in-worlds` |
| Level cap and curve | Per pet: `max-tier`, `tier-xp-formula` (evaluated with `%tier%`), `tier-placeholders` |
| Passive buffs | Per pet: `effects` list (supported effect `id` and formula `value`); global: `balance.*` and `effect-refresh-ticks` |
| Active skills | Per pet: `skills.<id>` including `enabled`, `type`, `trigger`, `target`, `chance.min/max`, `amount[-max]`, `cooldown-seconds`, `cooldown-min-seconds`, `duration[-max]-seconds`, `amplifier[-max]`, `effect`, `ward[-max]`, `radius`, and `max-targets` as applicable to the action |
| Nocturn debuff selection | `pets/nocturn.yml` → `skills.cripple.cripple-effects` (any nonempty subset of `slowness`, `weakness`, `blindness`; omission uses all three) |
| Fenrir summons | `pets/fenrir.yml` → `skills.iron_guard`: `summon-count[-max]`, `amount[-max]`, duration, cooldown and chance; global: `summons.owner-limit`, `summons.server-limit`, `balance.*` |
| Azrath rescue | `pets/azrath.yml` → `skills.last_covenant`: `enabled`, `chance.min/max` (default 100% if omitted), heal target `amount[-max]`, custom post-rescue buff duration and cooldown |
| Appearance / GUI | Per pet: `name`, `description`, `lore`, `gradient`, `style`, `icon`, `entity-texture`, `trail`, skill feedback, tier messages; global: `text`, `pet-entity`, `gui`, `tier-gui`, `tier-up`, `messages.yml` |
| Slots, activation, rewards and eggs | Global: `pet-slots`, `pet-egg`, `eggs`, `flight`, `protection`; per pet: `activate-conditions`, `grant-permission`, `tier-up-effects`, `spawn-egg` |
| Storage settings | `storage.autosave-seconds`, `storage.save-on-quit`; player XP, tiers, inventory, and egg ledger live in SQLite, not YAML |

Where indicated, `[-max]` denotes the optional maximum-tier counterpart
(e.g. `amount` and `amount-max`). See the shipped examples for complete keys.
Use `/abyssalpets validate` to validate the changed files, then
`/abyssalpets reload` to apply them. Invalid definitions do not replace the
current runtime config. Back up definitions and the database before changing
a progression curve or tier cap; lowering the cap can make higher stored tiers
unavailable under the new rules. For individual player XP management, use the
admin commands in-game, not direct database edits.

Not all implementation constants are game settings. Supported potion/action
types, maximum uptime and damage bounds, Azrath's 300-second minimum cooldown
and native totem mechanics, summon owner exclusion, region permissions, and
egg signing/reservation/replay protections remain enforced. Azrath's native
regeneration/absorption/fire-resistance base effects and the custom enhancements'
effect types/amplifiers are not individually configurable; the custom duration,
heal, chance, and cooldown are. Fenrir's pathfinding policy and attack cadence
are not YAML-editable safety/behavior internals.
