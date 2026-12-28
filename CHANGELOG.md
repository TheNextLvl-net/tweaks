# tweaks

## 3.6.0

### Minor Changes

- Support ServiceIO 3 and placeholders

  - The chat format and the messages for joining and leaving can use the placeholders of PlaceholderAPI (`<papi:player_ping>`) and MiniPlaceholders with ServiceIO installed
  - Tweaks offers placeholders itself: `tweaks_homes`, `tweaks_max_homes`, `tweaks_accepts_messages`, `tweaks_accepts_teleports`, `tweaks_vanished` and `tweaks_god`
  - ServiceIO 3.0.0-rc.0 or newer is required for anything that uses other plugins, such as prefixes and balances
  - `<group>` is now the name of the group and no longer its display name

## 3.5.2

### Patch Changes

- Update FastStats and inject token at build-time
