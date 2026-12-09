# Tracel

Tracel is a logging and rollback system for `Paper`, `Folia` and their forks. Click a block to see who placed, broke or opened it.

Run one command, and every block *and every item* goes back where it came from — even if it was crafted into something else,
stashed in an ender chest or dropped on death.

<br>

![Tracel](https://raw.githubusercontent.com/arnodoelinger/tracel/main/.github/images/hero.png)

<div align="center">
<a href="https://modrinth.com/plugin/tracel"><img src="https://i.imgur.com/C7yPsgr.png" height="48" alt="Modrinth"></a>
<a href="https://www.curseforge.com/minecraft/bukkit-plugins/tracel"><img src="https://i.imgur.com/p3OZHhH.png" height="48" alt="CurseForge"></a>
<a href="https://hangar.papermc.io/arnodoelinger/Tracel"><img src="https://i.imgur.com/EDIcQ6c.png" height="48" alt="Hangar"></a>
<a href="https://github.com/arnodoelinger/tracel"><img src="https://i.imgur.com/fd254hJ.png" height="48" alt="GitHub"></a>
<a href="https://discord.com/invite/uwMMZ2KWk6"><img src="https://i.imgur.com/g0O0JSQ.png" height="48" alt="Discord"></a>
<a href="https://ko-fi.com/arnodoelinger"><img src="https://i.imgur.com/L3Zx1Wu.png" height="48" alt="Ko-Fi"></a>
</div>

# What it records

If something changed, Tracel knows who did it and when — and can undo it.

- **Blocks** — placed, broken, exploded, burned, etc.
- **Containers** — what was taken, stored and moved between them
- **Items** — pickups, drops, crafts, trades, fishing
- **Entities** — spawns, kills, tames, breeding, leashes, vehicles, etc.
- **Players** — chat, commands, joins, deaths, teleports, hits, shots, experience
- **Nature** — fire, growth, flowing liquids and the rest of the world acting on its own
- **Edits** — `WorldEdit`, `FAWE`, and vanilla commands

And when something slips past every event — another plugin, a datapack, a command block quietly rewriting the world, Tracel still notices the change. Even blocks changed before Tracel was installed don't go blank.

Check how it works [here →](https://github.com/arnodoelinger/tracel/wiki/%C2%A72.-Features#226-unseen-changes)

<img src="https://raw.githubusercontent.com/arnodoelinger/tracel/main/.github/images/lookup.png" alt="Tracel: lookup in chat" />

# See how exact rollbacks work

<img src="https://raw.githubusercontent.com/arnodoelinger/tracel/main/.github/images/exact-rollback.png" alt="Tracel: exact rollback" align="right" width="460">

Someone blows up the warehouse. Half the server grabs the loot before you even log in — "it'll get rolled back anyway, right?".

One crafts it into blocks, one hides it in an ender chest, one dies at spawn with it. A classic rollback fixes the crater and leaves you digging through inventories for dupes.

With Tracel it's one command: `/tracel rollback`. Everything goes back, dropped items included.

Read more how rollback works [in the wiki →](https://github.com/arnodoelinger/tracel/wiki)

# And yes, it does all the usual stuff

<table>
<tr>
<td valign="top" width="33%">

### Something happened

- **Inspector** — click any block and read its full history
- **Lookup** — filter by player, time, radius, action or item
- **"Placed ×12"** instead of twelve identical log lines
- **Player report** — even for those who already logged off
- **Share evidence** as an encrypted link you can send

</td>
<td valign="top" width="33%">

### You need it undone

- **Preview** — blinking blocks only you can see
- **Undo** — rolled back the wrong guy? It happens
- **Crash-safe** — server died mid-rollback? It just continues
- **Presets** — type @grief, not the same boring flags
- **Safety limits** so nobody rolls back the whole map

</td>
<td valign="top" width="33%">

### For your server

- **`Paper`, `Purpur`, `Folia`** — support for 26.1–26.4
- **`Fabric`, `NeoForge`** — coming in Tracel 1.1.0 version
- **`CoreProtect` migrator** — bring your old history
- **`WorldEdit`, `FAWE`, Minecraft** edits get logged too
- **Auto-purge** and an informative status screen

</td>
</tr>
</table>

# Small. Fast. A little ridiculous.

<img src="https://raw.githubusercontent.com/arnodoelinger/tracel/main/.github/images/small-fast.png" alt="Tracel: small, fast and just crazy" align="left" width="460">

- **20× smaller** than `CoreProtect`. Same history: 36 GB vs 1.9 GB — and Tracel even logs a bit more
- **2.5× smaller** than `CoreProtect` on `DuckDB` — and `DuckDB` is one of the most efficient databases in the world
- **2–7× faster** rollbacks, depending on what blew up and how much
- **Follows every item across the server** — crafted, stashed in an ender chest or dropped on death

Still not convinced? [Check the benchmarks →](https://github.com/arnodoelinger/tracel/wiki/%C2%A74.-Benchmarks)

# Choose your logger

No logger, Tracel and `CoreProtect`. We won't tell you which one to be *(be the hacker)*.

<br>

![Tracel: noob, hacker, pro](https://raw.githubusercontent.com/arnodoelinger/tracel/main/.github/images/logger.png)

# Get started

Drop Tracel into `/plugins`, start the server, join as an admin. A setup wizard pops up, asks a couple of questions and
offers to bring your `CoreProtect` history along. That's it, you're done.

- [Install Tracel](https://github.com/arnodoelinger/tracel/wiki/%C2%A71.-Installation)
- [Coming from `CoreProtect`?](https://github.com/arnodoelinger/tracel/wiki/%C2%A71.-Installation#12-coming-from-coreprotect)
- [All commands and flags](https://github.com/arnodoelinger/tracel/wiki/%C2%A72.-Features)
- [The whole wiki](https://github.com/arnodoelinger/tracel/wiki)

- - -

<sub><img src="https://i.imgur.com/BDbw8NI.png" height="20" alt="Thanks to WHYSUMI for renders"></sub> ∙ Thanks to [@WHYSUMI](https://namemc.com/profile/WHYSUMI.1) for renders.
