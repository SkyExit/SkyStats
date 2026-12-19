## SkyStats | 2.5.0-BETA
- Added a **Player ranking** leaderboard for every category in the Server view to show who leads overall in each category (most blocks mined, most entities killed, most distance traveled, most play time, and more).
- Server hub category buttons now preview the current `#1` leader (with tie count).
- Added the `Player ranking ↔ Show statistics` toggle at footer slot `51` inside server category screens, showing the top three and your own rank right in the button tooltip.
- Each ranked player displays their category total, share of the server total, and hourly rate (except Play time). `Play time` uses Time played only and `Combat` ranks by Damage dealt. Category totals do not award duplicate medals.
- Clicking any player opens their profile and returns to the exact leaderboard page on Back; switching between statistics and player ranking avoids Back ping-pong loops.
