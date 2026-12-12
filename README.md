# PvpKits

Paper plugin (Paper 26.3, Java 25).

- **ESC menu button** (and `G` quick-actions): PvP Kits -> Open kit menu -> pick a kit. Also `/kits`.
- **Kits unlock by kills**: starter 0, sword & shield 5, axe 10, archer 15, UHC 25, dia pot 40, neth pot 55,
  spear 70, mace 85, crystal 100, spearmace 150.
- **/stats [player]** shows kills, deaths, K/D, streaks, rank and kit progress incl. playtime (also in the ESC menu).
- **/guide** and the ESC menu's "How the server works" button reopen the server guide.
- **Built-in login system** (replaces AuthMC - uninstall it): login/register screen on join, `/login`, `/register`,
  `/changepassword`, admin `/authadmin unregister|setpass|unlock`. Hashed passwords (PBKDF2), frozen until logged in,
  wrong-password lockout, login timeout, exact-name enforcement.
- **Crystal PvP repair**: blocks destroyed by end crystals are restored every `repair.interval-seconds`
  (default 300). Chests/barrels etc. are not restored (items would duplicate). `/repairworld` (op) repairs now.
- **Welcome screen** on join with server facts; players must tick a box and click Continue
  (first join only by default). Text is in `config.yml` under `welcome`.
- **/request <message>** sends a request to the player named in `request.admin-name` (default `KidsInABox_2`).
  That player uses **/viewrequests** (`/viewrequests done <id>`, `/viewrequests clear`).
- `/setkills <player> <n>` (op).

Everything is configured in `plugins/PvpKits/config.yml`. Data: `data.yml` (kills, accepted welcome),
`requests.yml` (requests).

## Build

    mvn package

## GitHub Actions

`.github/workflows/build.yml` builds on every push/PR. Push a tag like `v1.0.0` to publish a Release with the jar.

## Extras
- Equipping a kit no longer clears your inventory (see `equip-once-per-life` in config.yml).
- `/globalmessage <message>` (op) sets THE message: every player sees it on their next login and must wait
  `globalmessage.wait-seconds` (20) before they can continue. `/stackglobalmessage <message>` adds to it (shown
  together on one screen), `/clearglobalmessage` removes it.
- Joining players are hidden and can't take damage until they've logged in, accepted the guide and read any message.
- `/sethome`, `/home`, `/delhome` (3s warm-up, cancelled by moving/damage).
- Combat mode: logging out in combat wipes your inventory; ends when your opponent dies/leaves or after 15s.
- Pumpkin head overlay is removed.
