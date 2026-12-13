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
  (new players, then returning players every `welcome.repeat-days` days). Text is in `config.yml` under `welcome`.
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
  `globalmessage.wait-seconds` (10) before they can continue. `/stackglobalmessage <message>` adds to it (shown
  together on one screen), `/clearglobalmessage` removes it.
- Joining players are hidden and can't take damage until they've logged in, accepted the guide and read any message.
- `/sethome`, `/home`, `/delhome` (3s warm-up, cancelled by moving/damage).
- Combat mode: logging out in combat wipes your inventory; ends when your opponent dies/leaves or after 15s.
- Pumpkin head overlay is removed.
- **Teleport block**: crafted with 8 obsidian around 1 minecart (obsidian ring, minecart in the middle). Place it and
  right-click to pick a destination (3s warm-up, not in combat). Operators manage destinations with
  `/tpblockchange add <name>` (uses your position), `remove <name>`, `list`, `give [player]`.
  Players can place/break/use the block but can't add destinations. Explosions and pistons can't move it.
- **Private spots**: players save their own with `/tpspot add <name>`, `/tpspot remove <name>`, `/tpspot list`
  (max `tpblock.max-private-spots`, default 5). They show up in that player's teleport block menu only.

## Teleport block 3D model (resource pack)

The teleport block has a custom 3D model: a glowing-portal cube with a frame, and a spinning crystal floating above it.
The model lives in `resourcepack/`. Players without the pack just see a normal crying obsidian block with a floating
amethyst shard, so nothing breaks if they decline it.

1. Push this repo to GitHub (the pack is `resourcepack/PvpKitsPack.zip`).
2. In `server.properties` set (replace YOUR-USER/YOUR-REPO):

       resource-pack=https://raw.githubusercontent.com/YOUR-USER/YOUR-REPO/main/resourcepack/PvpKitsPack.zip
       resource-pack-sha1=0b423d42ae0e4d221e8ca84e615a7efea766be06
       resource-pack-prompt={"text":"Server pack: adds the teleport block model"}
       require-resource-pack=false

3. Restart the server. `/tpblockchange refresh` re-creates the models if one ever looks wrong.

If you change anything in the pack, run `python3 build_pack.py` inside `resourcepack/` (needs Pillow), commit the new zip,
and put the sha1 it prints into `resource-pack-sha1`.
- **Fullbright**: `/fullbright` (or `/fb`, or the ESC menu button) toggles permanent night vision with no icon or particles. It is saved per player and comes back after death, milk or relogging.
