# 1.0.0 Preview 5

## Highlights

- Release candidate
- New command: `/tracel see`: look into the inventory or ender chest of a player, and see what they had in the past
- Redstone is now credited to whoever set it off
- Damage, kicks, renames, raids, totems, taming, name tags, mounts, food, enchanting, anvils and player positions are now logged
- Rollbacks show their progress in a boss bar and can be canceled
- Rollbacks are refused far less often, and errors are easier to understand
- Bug fixes and improvements

## Server

### Features

- Release candidate
- Added `/tracel see` to look into the inventory or ender chest of a player. If the player is online, items can be taken out and put in
- Added the `a:inventory` and `a:ender_chest` actions to see what a player had when they joined, left, died or respawned
- Blocks, items and explosions set off by redstone are now credited to whoever started the signal
- Damage taken by players is now logged, including falls, lava and mobs
- Kicks are now logged, with who did it and the reason
- Name changes, raids, used totems, taming, name tags, mounts, food, enchanting and anvils are now logged
- Player positions are now logged, search them with `a:position`. Can be turned off in the config
- Added a boss bar with the progress of rollbacks and undos
- Added `/tracel rollback cancel` to stop a rollback that is still being planned
- Added `t:worldgen` to return an area to the way the world was generated. It always needs `#confirm`
- Added a button to repeat a rollback after it was undone
- Added a setting to turn off logging of `WorldEdit`
- API: added the new events and causes to the API

### Improvements

- Rollbacks now try again when items move while they are being planned, instead of being refused
- Other times, such as `t:forever`, no longer go back past the day `Tracel` was installed, use `t:worldgen` for that
- `#confirm` is now asked for as early as possible, and can no longer be saved in a preset
- Results of rollbacks and undos are now shown as a list
- Refused rollbacks now say why in plain words
- Commands, flags and actions are now sorted by how often they are needed
- `a:inventory` no longer finds item changes, use `a:item` instead
- Turning back pages in lookup is now instant, and the inspector reacts faster to clicks
- Lookup now says killed for mobs
- `/tracel status` now shows the version of `Tracel`
- Large explosions cause less lag
- All log messages now look the same and prettier
- Items lost in a rollback are now logged with what is missing, where, and who ran the rollback
- Now you can't teleport outside the world border
- Minor storage improvements
- The server is now stopped at once when the history cannot be written, instead of waiting for the disk to recover
- The server is now stopped when a history file goes missing or is changed by something else
- The server is now stopped when less than 256 MB of disk space is left, with warnings below 4 GB and 2 GB

### Fixes

- Fixed chests left empty and loot doubled after an undo
- Fixed the number of returned items in the result of a rollback
- Fixed the world being changed when the server stops during a rollback
- Fixed the block below showing up in the inspector after a refresh
- Fixed migration from 1.0.0 Preview 1 version to newer versions

# 1.0.0 Preview 4

## Highlights

- Support Minecraft 26.4.1
- Much faster rollbacks and undos, and smaller lag spikes while they run
- Rollbacks and undos cut short by a crash are finished on the next start now
- Added search and rollback of the whole server and all of history
- Now you can roll back to the world as it was generated, before `Tracel` was installed
- Added new search flags for text, names and entity types, and a way to leave things out
- Logging can be set for each world, and chosen blocks, items and players can be ignored now
- The history can be encrypted now
- Added option to create a life copy of the history on another disk
- Bug fixes and improvements

## Server

### Features

- Support Minecraft 26.4.1
- Added rollback past the day `Tracel` was installed: the area returns to the way the world was generated ([#40](https://github.com/arnodoelinger/tracel/pull/40))
- Added `forever` as a time, to search all of history
- Added search and rollback of the whole server and all of history
- Added several names in the item and block flags, like `i:diamond,netherite_ingot` ([#29](https://github.com/arnodoelinger/tracel/pull/29))
- Added the contains or `c:` flag to search signs, chat and commands ([#29](https://github.com/arnodoelinger/tracel/pull/29))
- Added the name flag to find entities and items by their custom name ([#29](https://github.com/arnodoelinger/tracel/pull/29))
- Added `!` to leave things out in the user, item, block, entity and action flags, like `u:!Steve` or `i:!dirt` ([#29](https://github.com/arnodoelinger/tracel/pull/29))
- Added the entity or `e:` flag to search and roll back by entity type, like `e:zombie,skeleton` ([#29](https://github.com/arnodoelinger/tracel/pull/29))
- Added confirmation for rollbacks and undos above 128,000 blocks, the limit is configurable ([#27](https://github.com/arnodoelinger/tracel/pull/27))
- Added settings for how many rollbacks can be undone and how far `/tracel near` looks ([#27](https://github.com/arnodoelinger/tracel/pull/27))
- Added logging settings for each world, logging can also be turned off there ([#36](https://github.com/arnodoelinger/tracel/pull/36))
- Added ignore lists for blocks, items and players ([#36](https://github.com/arnodoelinger/tracel/pull/36))
- Added encryption of the history on disk, off by default. Without the key the history cannot be read ([#36](https://github.com/arnodoelinger/tracel/pull/36))
- Added a second copy of the history in another folder, used to restore lost or damaged files ([#36](https://github.com/arnodoelinger/tracel/pull/36))
- Added translations for all lookup results and their exports ([#39](https://github.com/arnodoelinger/tracel/pull/39))
- Rollbacks and undos cut short by a crash are now finished or taken back on the next start ([#36](https://github.com/arnodoelinger/tracel/pull/36))
- API: added API search by text, name, several materials and entity types, exclusions, and rollback of a whole world or the whole server ([#29](https://github.com/arnodoelinger/tracel/pull/29))
- API: added a faster way to go through large histories in the API ([#42](https://github.com/arnodoelinger/tracel/pull/42))
- API: added `Java` support to the API for reading history, rollbacks, undos and scrubbing
- API: added API for scrubbing, rollbacks cut short by a crash, logging settings, ignore lists, encryption and the second copy

### Improvements

- Removed `/tracel player`, use lookup with the user flag instead
- Rollback by item now takes back only that item, crafts are still undone as a whole
- Removed the world and `w:` flags, use a world or a region as the scope instead ([#28](https://github.com/arnodoelinger/tracel/pull/28))
- Lookup now needs a time and a scope, like rollback ([#28](https://github.com/arnodoelinger/tracel/pull/28))
- Paste expiry is now written like other time settings, such as `1d` or `1w` ([#27](https://github.com/arnodoelinger/tracel/pull/27))
- Changed the default tick time of rollbacks to 10–40 ms ([#27](https://github.com/arnodoelinger/tracel/pull/27))
- Rollbacks and undos are much faster and use far less memory, including the first one after a start ([#32](https://github.com/arnodoelinger/tracel/pull/32), [#33](https://github.com/arnodoelinger/tracel/pull/33), [#35](https://github.com/arnodoelinger/tracel/pull/35), [#36](https://github.com/arnodoelinger/tracel/pull/36))
- Lookups by block or action are faster, and packing old history takes less load ([#34](https://github.com/arnodoelinger/tracel/pull/34), [#36](https://github.com/arnodoelinger/tracel/pull/36))
- `Tracel` no longer starts on a Minecraft version newer than it was tested on now, unless allowed in the config
- History files are now checked for damage once a day ([#36](https://github.com/arnodoelinger/tracel/pull/36))
- Rollback with filters now also takes back what the world did to those blocks afterwards, like grass grown over placed dirt ([#30](https://github.com/arnodoelinger/tracel/pull/30))
- Moved the setting for worlds with ignored unseen changes into the settings for each world, old configs are updated automatically ([#36](https://github.com/arnodoelinger/tracel/pull/36))
- Unified reading, rollbacks and scrubbing in the API. Plugins made for earlier previews have to be updated

### Fixes

- Fixed items lost or doubled when the server crashed soon after a rollback ([#36](https://github.com/arnodoelinger/tracel/pull/36))
- Fixed rollbacks and lookups that could mix up the order of changes ([#31](https://github.com/arnodoelinger/tracel/pull/31))
- Fixed fire that kept burning after a rollback, leftovers of fires and explosions, and blocks burned down while a rollback was starting ([#33](https://github.com/arnodoelinger/tracel/pull/33))
- Fixed logging of items and undos becoming slower the older the history got ([#35](https://github.com/arnodoelinger/tracel/pull/35), [#38](https://github.com/arnodoelinger/tracel/pull/38))
- Fixed crafts that could not be rolled back properly again after an undo ([#36](https://github.com/arnodoelinger/tracel/pull/36))
- Fixed buttons, pressure plates, tripwires and sculk sensors coming back pressed after a rollback ([#30](https://github.com/arnodoelinger/tracel/pull/30))
- Fixed dropped items coming back in the middle of the block instead of where they lay ([#36](https://github.com/arnodoelinger/tracel/pull/36))
- Fixed leashes, riders and armor stands not coming back as they were ([#36](https://github.com/arnodoelinger/tracel/pull/36))
- Fixed scrubbing another world drawing its blocks in the world you are in
- Fixed items from armor stands, item frames and paintings not being credited to whoever broke or blew them up ([#36](https://github.com/arnodoelinger/tracel/pull/36))
- Fixed mobs killed by an arrow from a dispenser not being credited to whoever set it off
- Fixed explosions of TNT lit by a mob's arrow not being credited to that mob
- Fixed eggs and other things mobs make themselves staying behind after a rollback ([#45](https://github.com/arnodoelinger/tracel/pull/45))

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
