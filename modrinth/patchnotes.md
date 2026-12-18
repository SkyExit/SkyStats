## SkyStats | 2.4.0-BETA
- Added the read-only **Vanilla Advancement Tracker** with `/advancements` (`/adv`, `/advance`) and optional `<player>` / `<UUID>` lookup.
- Switch seamlessly between `/stats` and `/advancements` for yourself or any player you inspect.
- Browse advancement categories, **All Advancements**, and a **Missing Advancements** view sorted by highest progress first.
- Completed advancements are enchanted and show their completion date and time. Incomplete advancements show a progress bar, missing criteria previews, and full Minecraft metadata (description, frame, hidden flag, parent, toast/chat-announce settings, rewards and technical ID).
- Toggle between local and server views. Server comparisons list **all players** (completed first by earliest completion timestamp with `#1 Server First!`, followed by incomplete players sorted by highest progress).
- Open any advancement for a full criteria checklist (missing first, awarded with timestamps) and browse the server-wide **Completion Leaderboard** ranked by completed advancements, server firsts, challenges and goals.
- Verified across **Paper 1.18**, **Paper 1.18.2**, **Paper 26.3** and **Folia 26.3** (109 unit tests + full live integration suite).