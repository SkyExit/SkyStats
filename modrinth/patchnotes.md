## SkyStats | 2.4.1-BETA
- Unified `/stats` and `/advancements` rendering into a single `MenuRenderer` with an identical 9-slot footer bar on every screen.
- Fixed footer positions: Back/Close (`45`), Context/Summary info card (`46`), universal Scope switch (`47`, Emerald/Diamond ↔ Gold), pagination (`48`/`49`/`50`), primary contextual action (`51`: Statistics ↔ Advancements on hubs, Filter on lists, Medal-tier jump on profiles), secondary contextual action (`52`: Sort / Parent / Player's advancements), and Refresh (`53`).
- Combined statistics category and item totals, server share, and hourly play-time rates into one clean hover card at slot `46`.
- Eliminated duplicate hub buttons: center slot (`22`) now holds Medal profile / Medal ranking on `/stats` and Missing Advancements / Completion Leaderboard on `/advancements` (with All Advancements directly below at `31`).
- Unified in-place scope and domain switching eliminates Back ping-pong loops and preserves `returnTo` across cross-menu navigation (including custom datapacks with more than 5 advancement tabs).
