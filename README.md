# Multiplayer Chess

A Fabric mod for Minecraft 1.21.11 that puts giant, block-built chess into your world. Play friends in teams, take on 22 character bots with their own styles and abilities, or try Crazy House, Giveaway and Atomic.

**Server-sided:** on a Fabric server, players join with an ordinary vanilla client and install nothing. It uses only vanilla blocks, items, sounds and particles. Works single-player too, use mods like Essential to play against friends in a single-player world.

## Contents

- [Features](#features)
- [Requirements](#requirements)
- [Installation](#installation)
- [How to play](#how-to-play)
- [Game modes](#game-modes)
- [Bots](#bots)
- [Commands](#commands)
- [Building your own pieces](#building-your-own-pieces)
- [Saved data](#saved-data)
- [Building from source](#building-from-source)
- [Project layout](#project-layout)
- [Status and known limits](#status-and-known-limits)
- [License](#license)

## Features

- Giant 3D boards built high in the sky, with flight while you play
- Click-to-move with highlighted squares for legal moves, captures, check and the last move
- Animated pieces: they slide across the board, and knights jump
- Premoves, promotion choice and draw offers
- Match clocks with presets or a custom time and increment
- Public lobbies, private invites and team games where teammates take turns
- Elo bots from 400 to 2400, plus 22 character bots with chat lines
- Three extra game modes for human players
- Two piece sets, and tools to build your own
- Saved game history with PGN export for staff
- Boards are protected from breaking, explosions, pistons and fluids

## Requirements

| What | Version |
|---|---|
| Minecraft | 1.21.11 |
| Fabric Loader | 0.16.0 or newer |
| Fabric API | the build for 1.21.11 |
| Java | 21 or newer |

## Installation

### On a server

1. Set up a Fabric server for Minecraft 1.21.11 using the installer from [fabricmc.net](https://fabricmc.net/use/server/).
2. Download [Fabric API](https://modrinth.com/mod/fabric-api) for 1.21.11.
3. Get the chess mod `.jar` from this repository's Releases page, or [build it yourself](#building-from-source).
4. Put both jars in the server's `mods` folder.
5. Start the server, join it and type `/chess`.

### In single player or LAN

1. Install Fabric Loader for 1.21.11 with the [Fabric installer](https://fabricmc.net/use/installer/).
2. Put Fabric API and the chess mod `.jar` in your `.minecraft/mods` folder.
3. Start the Fabric profile, open a world and type `/chess`.

### Updating or removing

To update, stop the server and replace the old jar. Before removing the mod, finish or close all matches with `/chess remove` so the boards are cleared, and make sure anyone who was playing has joined again and received their inventory back.

### Update checks

When the server starts, the mod asks GitHub whether a newer release exists. If one does, operators see a message with a download link. Nothing is downloaded or installed for you.

## How to play

Type `/chess` to open the menu.

| Menu | What it does |
|---|---|
| **Play a Bot** | Pick an Elo bot or a custom bot, choose your side and time, and start |
| **Create Lobby** | Choose pieces, side, public or private, time and game mode |
| **Join Match** | See and join open public lobbies |
| **Chess Sets** | Choose how the pieces look |
| **Your Lobby** | Start, add or remove bots, change settings, invite, leave or close |

### During a match

- **Move:** right-click one of your pieces, then a highlighted square.
- **Promote:** pick the new piece from the items you're offered.
- **Premove:** while it's your opponent's turn, right-click your piece and then a target. Left-click a board block to cancel your premoves. A premove that's no longer legal is cancelled.
- **Draw or resign:** use `/chess draw` or `/chess resign`.
- **Rematch or leave:** after a game, right-click the green or red item in your hotbar. A rematch swaps colours.

### What happens to you when a match starts

You're taken to a board high in the Overworld and can fly (double-tap jump). Your inventory is saved and cleared, then restored along with your position when you return. You're pulled back if you fly more than 40 blocks past the board's sides or 5 blocks below its floor.

### Time controls

`1+0`, `3+0`, `3+2`, `5+0`, `5+3`, `10+0`, `10+5`, Unlimited (the default), or a custom time of 1 to 180 minutes with a 0 to 60 second increment.

### Lobby rules

- Invitations expire after 2 minutes.
- You can host up to 2 boards at once (operators have no limit).
- If it's an offline player's turn, the match pauses. If another player is online and waiting, the absent player is removed after 2 minutes.
- A finished board is cleared after 90 seconds unless the host uses `/chess keep`.

## Game modes

Choose the mode in Create Lobby or Your Lobby. Only Standard allows bots.

| Mode | Rules |
|---|---|
| **Standard** | Ordinary chess |
| **Giveaway** | Capturing is compulsory and there's no check. The king is an ordinary piece and pawns can promote to one. Win by losing all your pieces or having no legal move |
| **Atomic** | A capture explodes: the capturing piece, the captured piece and all non-pawn neighbours are removed. Win by blowing up the enemy king, or by checkmate. Kings cannot capture |
| **Crazy House** | Captured pieces go to your pocket. On a later turn, hold one from your hotbar and right-click an empty square to drop it. Pawns can't be dropped on the first or last rank |

## Bots

**Elo bots:** Beginner (400), Casual (800), Club player (1200), Strong (1600), Expert (2000) and Master (2400).

**Custom bots:**

| Bot | Elo | What makes them different |
|---|---|---|
| Evil Levy | 2500 | Loves rooks and lightning. Don't stalemate him |
| Marloww | 800 | Plays illegal moves; only his king behaves |
| ChatGPT | 2800 | Forgets pieces, summons replacements, calls false checks and may reject your move |
| Dream | 2400 | Double king move, clutch defence and a speedrun mode when losing |
| Villager | 1000 | Loves pawns and offers you odd trades |
| Notch | 2400 | Places an extra pawn once per game |
| Creeper | 1400 | Blows up one of your pieces once per game |
| Enderman | 1800 | Teleports a piece once per game |
| Warden | 1600 | Only hears nearby pieces and the last one moved |
| Skeleton | 1900 | Long-range sniper with arrow captures |
| Zombie | 300 | Mostly random, sometimes shockingly good |
| Mr Random | 500 | Completely random legal moves |
| Grandma | 600 | Thinks for ages and loves taking pawns |
| The King | 100 | Moves his king whenever he can |
| The Pawn | 400 | Obsessed with promotion |
| The Coward | 900 | Avoids captures and runs from danger |
| The Copycat | 1200 | Mirrors your last move when he can |
| The Intern | 700 | Sensible-looking, usually terrible moves |
| The Tryhard | 2800 | Takes a casual game far too seriously |
| The AFK | 0 | Moves at the last second, or never |
| The Gambler | 1500 | Rolls a die before some moves |
| Stockfish | 2800 | The mod's strongest, with no tricks. This is the built-in engine, not the real Stockfish |

Elo numbers are rough labels, not measured ratings. For bots that don't search (such as The King or Mr Random) the number is only for show.

Calculating bots take at most 5 seconds to work out a move, though some wait longer on purpose. To add or change a bot, see the [bot guide](src/main/resources/data/chess/bots/README.md).

## Commands

### Everyone

| Command | What it does |
|---|---|
| `/chess` | Open the menu |
| `/chess challenge <players...>` | Make a lobby and invite up to 8 players |
| `/chess accept`, `/chess deny` | Answer an invitation |
| `/chess invite <player>` | Invite someone to your match |
| `/chess leave` | Leave your match |
| `/chess resign` | Resign |
| `/chess draw [accept\|decline]` | Offer or answer a draw |
| `/chess trade accept\|decline` | Answer the Villager's trade |
| `/chess moves` | Get your match's move list (PGN) |

### Match host or operator

| Command | What it does |
|---|---|
| `/chess end` | End the match |
| `/chess reset` | Start again from the beginning position |
| `/chess kick <name>` | Remove a player |
| `/chess keep` | Keep a finished board |
| `/chess remove` | Close the match and restore the original blocks |

### Operators only (level 2 and above)

| Command | What it does |
|---|---|
| `/chess history` | List saved games |
| `/chess history find <search>` | Search, for example `Steve vs Alex 7d` |
| `/chess history page <n>`, `show <id>` | Browse results or view one game |
| `/chess board create [squareSize]` | Build a board on the ground (square size 5 to 21, default 9) |
| `/chess board list\|info\|redraw\|reset\|remove` | Manage boards (`list` takes no id; the others take one) |
| `/chess board move <id> <move>`, `fen <id> <fen>` | Testing tools for boards with no match |
| `/chess set ...`, `/chess piece ...` | Make piece sets (below) |

## Building your own pieces

Operators can build their own chess pieces and group them into new chess sets, right in the game. No coding or restart is needed. In single player, turn on **Allow Commands**.

The mod includes two sets: **Original** (3D) and **2D Pieces**.

### Tutorial: make a chess set

**1. Create the set.** Give it a name, a description and the item that represents it in the menu:

```
/chess set create "Candy Chess" "Sweet pieces" minecraft:pink_concrete
```

This also selects your new set for editing.

**2. Build a piece** somewhere with room around it, such as a flat world or an open field.

- Make it fit a **7 x 7** floor. It can be taller than it is wide.
- Face white pieces **north** and black pieces **south**, so they look at each other. This matters for shapes like knights.
- Build all 12: a pawn, knight, bishop, rook, queen and king in both colours.

**3. Get the selection tool.** Run this with the colour and piece you're saving:

```
/chess piece create white pawn
```

You'll receive a golden hoe.

**4. Select your build.** Left-click a block at one bottom corner of the 7 x 7 floor, then right-click the opposite corner at the height of the piece's top. Select only the piece, not the ground under it. If a corner needs to be in mid-air, stand there and use `/chess piece pos1` or `pos2`.

**5. Save it.**

```
/chess piece save white pawn
```

**6. Check it.** `/chess piece preview white pawn` places a copy in front of you, and `/chess piece preview clear` removes it.

**7. Repeat steps 2 to 6** for the other pieces. `/chess piece list` shows which are saved. Any you skip use the Original piece.

**8. Play with it.** Type `/chess`, open **Chess Sets** and click your set.

### Changing a set later

The game forgets which set you were editing when the server restarts, so select it first. **Otherwise you'll be saving over pieces in the Original set.**

```
/chess set list
/chess set edit chess_3
```

Use the id shown by `list`. Then rebuild and save any piece, or change the set's details with `/chess set name`, `describe` or `icon`. `/chess piece delete <colour> <piece>` removes a saved piece.

### Adding a set to the mod

A new set is saved only in that world. To include it in the mod itself, run `/chess piece export all`, then [build the mod](#building-from-source). In a development run the files go into `src/main/resources`; otherwise they go into a `chess_export` folder whose `data` folder you copy there.

## Saved data

Everything is stored in the world's `chess` folder, including matches, game history, custom pieces and temporarily stored inventories. Include it in your backups, and don't delete the `stash` folder while players are in matches.

## Building from source

You need JDK 21.

```
git clone <this repository's URL>
cd <folder>
./gradlew build        # Windows: gradlew.bat build
```

The mod jar is created in `build/libs/`. Use the main jar, not the `-sources` one.

### Tests

The chess engine, match logic and bot logic are plain Java and can be tested without Minecraft. Run this from the project root in bash:

```bash
mkdir -p out outt
javac -d out $(find src/main/java/com/yourname/chess/{engine,match,bots} -name "*.java") \
  src/main/java/com/yourname/chess/mc/board/{Geometry,Labels}.java
javac -d outt -cp out $(find src/test -name "*.java")
for f in src/test/java/com/yourname/chess/*Tests.java; do
  java -cp outt:out com.yourname.chess.$(basename "$f" .java)
done
```

On Windows with Git Bash, use `"outt;out"` instead of `outt:out`.

## Project layout

| Path (under `src/main/java/com/yourname/chess`) | Contents |
|---|---|
| `engine` | Chess rules, search and game mode variants |
| `bots` | Bot profiles, dialogue, commentary and memory |
| `match` | Clocks, premoves, history and other match logic |
| `mc` | Minecraft code: boards, menus, commands and effects |
| `mixin` | Board protection hooks |

Bot profiles, dialogue and the bundled pieces are in `src/main/resources/data/chess`. Tests are in `src/test`.

## Status and known limits

The mod is in development. The plain-Java logic has automated tests, but several in-game features still need more play-testing. Please report problems through GitHub issues.

- Creating a lobby can cause a short lag spike while the area under the new board generates.
- All players in a match arrive at the same spot above the board.
- PGN from games with special bot abilities may not open in other chess programs.
- Crazy House drops can't be premoved.

## License

[MIT](LICENSE). You can use, change and share this code, as long as you keep the copyright and license notice.
