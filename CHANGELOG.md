# 1.0.0 Preview 3

## Highlights

- Large rollbacks are several times faster
- Simplified Chinese translation
- Added benchmarks to wiki
- Bug fixes and improvements

## Server

### Features

- Simplified Chinese translation ([#22](https://github.com/arnodoelinger/tracel/pull/22))
- Benchmarks ([click to see](https://github.com/arnodoelinger/tracel/wiki/%C2%A74.-Benchmarks))

### Improvements

- Large rollbacks and undos are several times faster and use far less memory ([#23](https://github.com/arnodoelinger/tracel/pull/23))
- Lookups over old history are faster when the same area is asked about again
- Lag spikes caused by the GC no longer count against `Tracel`'s tick budget
- Vanilla commands are now logged from command blocks, functions and any execute chain, and attributed to whoever ran them ([#26](https://github.com/arnodoelinger/tracel/pull/26))
- Items given or cleared by command and structures made with place are credited to whoever typed the command
- Item, loot and data commands on containers and mobs are logged
- A damaged history file no longer hangs the server on start: it is refused with a clear error ([#24](https://github.com/arnodoelinger/tracel/pull/24))
- Codebase improvements ([#20](https://github.com/arnodoelinger/tracel/pull/20))

### Fixes

- Fixed `Windows` storage crash while sync directory operation
- Fixed lookups never replying on Minecraft 26.4 and crash because of it
- Fixed numbers and dates in messages and files being formatted differently depending on the server's language
- Fixed rollbacks and container restores that kept running after being stopped

# 1.0.0 Preview 2

## Highlights

- Public API
- Support Minecraft 26.4
- New command: `/tracel scrub`: scroll the mouse wheel and see how history changes
- `WorldGuard` regions can be used as a scope now
- History takes far less space on disk
- Significantly improved rollback and undo performance, especially for large operations
- Natural changes say what caused them: lightning, fire, flowing liquids or growth
- Beacon effects, Copper Golem, lodestone settings, beds, fishing, pushed minecarts, villager trades, teleports, shelves, entity damage and experience orbs are now logged
- Explosions of beds and respawn anchors are put down to the player who used them
- Block changes the server never reports, made by other plugins, datapacks or command blocks, are now noticed and logged too
- Blocks changed before `Tracel` was installed are now found
- Developer mode
- Bug fixes and improvements

## Server

### Features

- Public API
- Support Minecraft 26.4 and its new features (new blocks, mechanics, etc.)
- New command: `/tracel scrub`. Scroll the mouse wheel and the blocks around you go back and forth through their history
- Block changes the server never reports, made by other plugins, datapacks or command blocks, are now noticed and logged too
- Blocks changed before `Tracel` was installed are now found
- `WorldGuard` regions can be used as a scope
- Experience orbs are now rolled back like items
- Natural changes now identify their causes (lightning, fire, flowing liquids or growth), with lightning attribution
  preserved as fires spread
- Trident-summoned lightning is attributed to the player who threw the trident
- Entity damage is now logged
- Teleports are logged, including commands, ender pearls, chorus fruit and portals
- Villager and wandering trader trades record items bought and payment made
- Item frame and armor stand interactions are now logged, including items moved, rotations and equipment changes
- Shelf interactions are now logged 
- Sign edits show the old and new text on hover
- Fishing catches record what was caught
- Minecart pushes record who moved the cart and where
- Copper Golem actions are now logged
- Pushing a TNT minecart attributes its subsequent explosion to the player who pushed it
- Bed interactions, including use and sleeping, record the player and location
- Changes to a beacon's effects are now logged, with the names of both effects
- Setting a compass to a lodestone is now logged with the lodestone's position

### Improvements

- Stored history takes far less space on disk
- Mobs are recorded without their short-lived state now
- Optimized falling blocks logging
- Items dropped across many places at once are recorded once instead of once for every place they touched
- Improved cell attribution logic
- Significantly improved rollback and undo performance, especially for large operations, while reducing memory usage and
  the amount of data recorded for large rollbacks
- The flag that shows everything the world did on its own is now called `#natural` instead of `#world`, and natural also works as an action now
- `/tracel near` is now for operators only by default
- Causes and killers in lookup lines now start with a capital letter
- Lookups are tens of times faster, and the bigger the result the bigger the gain
- The plugin is about 20% lighter now
- Updated project dependencies

### Fixes

- Rollback no longer breaks crafts outside its scope when their output is split across multiple locations
- Undo now skips chests modified since rollback instead of aborting the entire operation
- A restart no longer makes rollback forget arrows still lying in the world, the page a lectern book was open at, or
  the wear on tools owed to offline players
- Rollback now correctly removes creative-mode books from lecterns, discs from jukeboxes, food from campfires and items  from shelves without removing the containers
- Books restored to lecterns now open at their previous page
- Fixed duplicate inspector logs
- The inspector now finds entity damage across the entity's movement history
- Fixed interactions while inspector is activated
- A missing index file now prevents startup with a clear error
- Damaged history is now detected and reported
- Corruption in recent write files now prevents startup
- A disk that fails to write no longer leaves history silently unsaved or the server running out of memory
- A power cut no longer stops `Tracel` from starting
- Fixed rare cases where a failing disk made lookups show outdated history
- Fixed a server freeze that players could cause with `/fill`, `/clone` or `/setblock` without being allowed to use them
- Clicking very fast with the inspector, for example with an autoclicker, no longer piles up lookups on the server
- Inspecting a mob finds its history much faster

# 1.0.0 Preview 1

## Highlights

- Lookup / inspect system
- Item provenance ledger
- Crash-safe and exact rollback system
- Rollback preview and undo
- Compact custom storage (~200 B per event)
- `CoreProtect` migrator
- Export / import
- Auto-purge system
- Status and health monitoring
- First-run setup wizard
- Context-aware command suggestions
- Flags and presets for lookups and rollbacks
- `Paper` and `Folia` support (26.1–26.3)
- `WorldEdit` and `FAWE` integration
- `LuckPerms` integration
- Update notifications (can be turned off)
- English and Russian language support
- Wiki

## Server

### Features

- Log blocks, items and containers, entities, projectiles, chat, commands, sessions and deaths
- Track every item through splits, crafts and containers with a provenance ledger
- Lookup with paged, folded results, hover details, click-to-teleport and paste export
- `/tracel inspect` to read the history of any block or container with a click
- `/tracel near` and `/tracel player` for quick checks and one-screen player reports
- Filter by player, time, radius, world, action, block and item, with date and range support
- Rollback to the state at the start of the time window, following items to where they are now
- Rollback preview with blinking blocks, shown only to you
- Undo for every rollback, per player
- Rollbacks are journaled, resume after a crash and never duplicate items
- Rollback safety limits for radius and entity restores
- Named flag presets, per player or for the whole server
- `/tracel status` health screen with a disk guard for critically low space
- Export and import of the whole history as a compressed snapshot
- Purge by category, age, world or player with a preview, plus configurable auto-purge
- `CoreProtect` history migration, read-only
- `WorldEdit` and `FAWE` edits are logged
- First-run wizard for retention, safety limits and logging
- Tab completion with tooltips that hides flags that do not fit together
- English and Russian messages, overridable per key
- `config.toml` with automatic migration and safe fallbacks for bad values
- And more...
