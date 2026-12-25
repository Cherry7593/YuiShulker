<p><img src="docs/icon.svg" alt="YuiShulker" width="64" height="64" /></p>

# YuiShulker

English · [简体中文](README.md)

Portable shulker boxes for **Paper / Folia 26.2+**: zero database, native Folia support, end-to-end dupe protection and a lossless drop-in replacement for AxShulkers.

## Highlights

- **Zero database**: no H2, SQLite, MySQL or NBT-API. The vanilla container data stored on the shulker box item is the single source of truth, so there is no database that can grow to many gigabytes
- **Native Folia**: never touches the legacy global scheduler. Player UI work runs on the entity scheduler and container writes run on the block's region scheduler and shared state only uses concurrent maps and immutable config snapshots
- **End-to-end dupe protection**
  - One open shulker box per player. While it is open, its slot is fully locked against clicks, shift-clicks, number keys, offhand swaps, drops, double-click collecting and creative overwrites
  - Shulker boxes cannot be nested (including inside bundles), and an item blacklist by material or name keyword is available; items carrying the vanilla `equippable` component (such as cosmetic shulker hats/helmets) are automatically ignored
  - Changes are snapshotted on the next tick and submitted for writeback. Each write verifies a runtime session marker; if the box was confiscated or moved away, the menu is cleared and closed immediately so no ghost items survive
  - Closing, quitting, being kicked, dying, changing worlds, and using portals submit a final write and remove the session marker. Plugin shutdown attempts a final synchronous cleanup
  - Session markers left behind by a crash are detected and cleaned on the next open or with `/yuishulker clean`
- **Smooth quality-of-life touches**
  - Right-click another shulker box in your own bottom inventory while a box is already open to seamlessly switch without closing the screen first
  - Manually closing a box takes you back to the original vanilla workstation or shared container by default. Ender chests are opt-in. Switching boxes never takes you back through earlier boxes. World blocks must still be valid and within 8 blocks
  - Right-click an empty player or ender chest slot while holding a shulker box on the cursor to atomically extract its first non-empty item (empty boxes fall back to normal placement), and use **bidirectional quick insert** (right-click a filled slot with a cursor shulker box, or right-click a shulker box with an item on the cursor) to stack items straight in with full anti-nesting and blacklist checks
  - Right-click shulker boxes in your own bottom inventory while viewing vanilla containers or workstations, or edit different slots of the same double chest concurrently. Entity inventories and third-party plugin menus are excluded
  - Built-in **Quick Shulker** client mod protocol support: open held or hovered shulker boxes via keybind, seamlessly switch to another box in your inventory, and press again on the active box to close and return to your inventory (shulker boxes only, zero NMS)
- **Lossless AxShulkers migration**: legacy tags such as `AxShulkers-UUID` are stripped on open while contents, names, enchantments and all other vanilla data are kept
- **Observability**: `/yuishulker status` shows active sessions, total opens and blocked attempts

## Requirements

| Item | Requirement |
| --- | --- |
| Server | Paper or Folia 26.2+ |
| Java | 25 |

## Opening

| Method | Action | Config | Permission |
| --- | --- | --- | --- |
| Hand | Right-click the air while holding a shulker box in either hand | `opening.from-hand` | `yuishulker.open.hand` |
| Inventory | Right-click a shulker box in your own inventory, including while another box or a vanilla container/workstation is open (seamless box switching) | `opening.from-inventory` / `opening.from-vanilla-containers` | `yuishulker.open.inventory` |
| Ender chest | Right-click a shulker box with an empty cursor in your own ender chest (optional auto-return on manual close) | `opening.from-enderchest` / `opening.return-to-enderchest` | `yuishulker.open.enderchest` |
| Container edit | Right-click a shulker box with an empty cursor in a single, double or trapped chest or barrel. Moving more than 8 blocks from its center saves and closes it | `opening.edit-in-containers` | `yuishulker.use` + `yuishulker.modify` |
| Container peek | Preview shulker boxes in read-only containers or in chests and barrels when editing is disabled | `opening.peek-in-containers` | `yuishulker.use` |
| Cursor quick extract | Right-click an empty player or ender chest slot while holding a shulker box on the cursor to extract the first non-empty item | `opening.cursor-quick-extract` | `yuishulker.open.*` + `yuishulker.modify` |
| Cursor quick insert | Right-click a filled slot with a cursor shulker box, or right-click a shulker box in your inventory/ender chest with an item on the cursor to insert it | `opening.cursor-quick-insert` | `yuishulker.open.*` + `yuishulker.modify` |
| Quick Shulker keybind | With the Quick Shulker client mod, press your keybind while holding or hovering a shulker box to open/switch, or press again on the active box to close back to inventory | `opening.quickshulker-protocol` | `yuishulker.open.*` |

Shulker boxes inside shared containers: only single/double chests, trapped chests and barrels allow read-write, guarded by a zero-database in-memory coordinate lock (`opening.edit-in-containers`, enabled by default, requires `yuishulker.modify`; when disabled it falls back to `opening.peek-in-containers`; players without modify permission can only preview). Hoppers, droppers, dispensers and shulker box blocks stay read-only (pure in-memory snapshot, zero writeback). Entities and third-party plugin menus do not respond. Stacked shulker boxes must be split before opening.

**Server operators:** Container editing relies on hopper movement events. Keep the Paper world setting `hopper.disable-move-event: false`. The plugin checks every world on enable, reload and world load. Worlds set to `true` are automatically downgraded to read-only with a single console warning; `/yuishulker status` lists downgraded worlds and worlds whose setting could not be read. A world whose first read fails is also treated as read-only; if a later read fails, the last known result is kept and a warning asks you to check the config files.

The check uses a Paper API that reads the **config files on disk**, which may differ from the values the server is running with. If you edit the file without restarting, the running value still applies and the plugin cannot detect it. Restart the server after changing this setting instead of only running `/yuishulker reload`. A world confirmed as disabled stays read-only until the server restarts or that world is loaded again. Do not hot-reload the plugin itself after editing the file, as that discards this record.

Before hot-unloading the plugin, disable container editing and run `/yuishulker reload` to let active edits finish saving.

## Commands

Main command `/yuishulker`, aliases `/yshulker` and `/ys`.

| Command | Description | Sender |
| --- | --- | --- |
| `/yuishulker return [workstation\|container\|enderchest\|all] [on\|off\|default]` | View or customize personal auto-return preferences (zero-database, stored on player PDC; requires `yuishulker.use`) | Player |
| `/yuishulker status` | Toggles, language, active sessions, total opens, blocked attempts and worlds downgraded to read-only container editing | Player / console |
| `/yuishulker reload` | Reload config and language files; disabling the plugin safely saves every open box first | Player / console |
| `/yuishulker version` | Plugin version and runtime summary | Player / console |
| `/yuishulker clean` | Remove stale session markers and legacy tags from the shulker box in your main hand | Player |

`/yuishulker return` requires `yuishulker.use` (granted to everyone by default); all other admin subcommands require `yuishulker.admin`.

## Permissions

| Permission | Default | Description |
| --- | --- | --- |
| `yuishulker.use` | everyone | Open portable shulker boxes |
| `yuishulker.modify` | everyone | Modify contents; without it boxes are read-only |
| `yuishulker.open.hand` | everyone | Open from hand |
| `yuishulker.open.inventory` | everyone | Open from inventory |
| `yuishulker.open.enderchest` | everyone | Open from ender chest |
| `yuishulker.bypass.cooldown` | op | Skip the opening cooldown |
| `yuishulker.bypass.blacklist` | op | Skip the item blacklist |
| `yuishulker.bypass.worlds` | op | Skip the world blacklist |
| `yuishulker.bypass.commands` | op | Run commands while a box is open |
| `yuishulker.admin` | op | Admin commands |

## Configuration

See the fully commented [`config.yml`](src/main/resources/config.yml). Apply changes with `/yuishulker reload`.

| Key | Default | Description |
| --- | --- | --- |
| `enabled` | `true` | Master switch |
| `language` | `zh_CN` | Language; `zh_CN` and `en_US` are bundled, custom files can be added under `lang/` |
| `opening.from-hand` | `true` | Open by right-clicking the air |
| `opening.hand-require-sneak` | `false` | Require sneaking for hand opening |
| `opening.from-inventory` | `true` | Open from inventory |
| `opening.from-vanilla-containers` | `true` | Allow operating shulker boxes in your own bottom inventory while viewing vanilla containers/workstations |
| `opening.peek-in-containers` | `true` | Right-click shulker boxes inside real-world vanilla shared containers for read-only peeking |
| `opening.edit-in-containers` | `true` | Allow read-write of shulker boxes inside single/double chests, trapped chests and barrels (requires `yuishulker.modify`, in-memory coordinate lock); when disabled, falls back to read-only peek |
| `opening.from-enderchest` | `true` | Open from ender chest |
| `opening.return-to-enderchest` | `false` | Automatically return to the ender chest after manually closing a box opened from it |
| `opening.return-to-workstation` | `true` | Return to the original crafting table, anvil, furnace or other supported workstation on manual close. Excludes trading and lecterns |
| `opening.return-to-container` | `true` | Return to the original shared container on manual close after editing, previewing or opening a box in your own inventory. Edits are saved and unlocked before returning |
| `opening.cursor-quick-extract` | `true` | Right-click an empty slot with a cursor shulker box to extract its first non-empty item |
| `opening.cursor-quick-insert` | `true` | Bidirectional right-click quick insert between cursor and shulker box |
| `opening.quickshulker-protocol` | `true` | Compatibility with the Quick Shulker client mod protocol (shulker boxes only) |
| `opening.allow-in-creative` | `true` | Allow in creative mode |
| `opening.cooldown-ms` | `0` | Opening cooldown in milliseconds |
| `sounds.open` / `sounds.close` | vanilla shulker sounds | Leave empty to disable |
| `protection.disable-commands-while-open` | `true` | Block commands while a box is open |
| `protection.command-whitelist` | `[]` | Commands still allowed while open |
| `protection.disable-moving-while-open` | `false` | Close on movement; no move listener is registered when off |
| `protection.disable-shulker-placing` | `false` | Disallow placing; right-clicking blocks then opens the box |
| `protection.disable-shulker-dispensing` | `false` | Stop dispensers from placing shulker boxes |
| `protection.undestroyable-shulkers` | `false` | Dropped shulker boxes ignore lava, fire, cactus and other damage |
| `restrictions.blacklisted-worlds` | `[]` | Worlds where portable opening is disabled |
| `restrictions.blacklisted-items` | `[]` | Banned items by `material` and/or `name-contains` |
| `migration.clean-legacy-tags` | `true` | Strip legacy plugin tags automatically |
| `migration.legacy-keys` | `[AxShulkers-UUID]` | Legacy tag names to strip |

## Migrating from AxShulkers

1. Stop the server, remove AxShulkers and install YuiShulker
2. Keep `migration.clean-legacy-tags: true`. Old boxes lose their `AxShulkers-UUID` tag the next time they are opened, with contents untouched. Admins can also hold a box and run `/yuishulker clean`
3. Once everything runs fine, delete the AxShulkers database files

> If `enable-obfuscation` was enabled in AxShulkers, contents only lived in its database and the items themselves are empty. Disable that option and let players open their boxes once before migrating

## Building

```bash
./gradlew clean test build
```

The plugin jar is `build/libs/YuiShulker-<version>.jar`. The `-plain` jar is an intermediate artifact without the bundled Kotlin runtime and should not be deployed.

## License

[MIT](LICENSE)
