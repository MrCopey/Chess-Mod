# Bot chat lines

Chat responses for the custom bots. Nothing in the code reads these files yet; they are the data the bot
personalities will be built on.

- `index.json` lists every bot (`id`, `number`, `name`, `file`) and every event key with its original
  heading (`events.<key>.title`) and which bots have lines for it (`usedBy`).
- `dialogue/<id>.json` holds one bot: `lines` maps an **event key** to a list of lines. A bot says one line
  from the list for that event (pick at random, avoid repeating the last one).
- Text is stored exactly as written. Files are UTF-8; read them with an explicit UTF-8 reader.
- `placeholders` (when present) lists `[token]` markers inside lines that the code must fill in
  (Dream: `[hunter_count]` is a number, and `[S]` means add an "S" when that number is not 1, as in
  "1 HUNTER" / "3 HUNTERS").
- Not every bot has every event. Events only some bots have: `moving_or_sacrificing_the_rook` (Evil Levy),
  `capturing_his_own_piece` (Marloww), `summoning`, `summoning_a_queen` (ChatGPT), `successful_clutch` (Dream).
  Code should fall back to nothing (stay silent) when a bot has no lines for an event.
- The roster is 22 bots, numbered 1-22 in `index.json`. Warden (9) only has four events, all `...`.

---

# Adding a bot (no code needed)

A bot is two files plus one entry in `index.json`:

1. `dialogue/<id>.json`: its lines (already done for every bot).
2. `profiles/<id>.json`: who it is. Copy `profiles/evil_levy.json` and change it:

```json
{
  "id": "evil_levy",
  "displayName": "Evil Levy",
  "elo": 2500,
  "style": { "rookBonusCp": 25 },
  "commentary": { "speakChance": 0.6, "quietPlies": 2, "idleMinSeconds": 25, "idleMaxSeconds": 60 },
  "abilities": {
    "lightning": { "chance": 0.4, "onEvents": ["capturing_a_queen", "check"] },
    "laser": {},
    "stalemateWrath": { "kickMessage": "{player} stalemated {bot}" }
  }
}
```

| Field | Meaning |
|---|---|
| `elo` | strength (400 to 2800; labels are estimates, not measured) |
| `style.rookBonusCp` | small bonus for moving a rook, only used to pick between moves the search rates about equal |
| `style.rangedBonusCp` | Skeleton's style, same tie-break idea: +this for a bishop/rook/queen moving 3+ squares, +this for a rook/queen landing on a pawn-free file, half of it taken off for a piece landing next to an enemy piece that is not a pawn or king |
| `style.pawnCaptureBonusCp` | same idea for capturing a pawn ("loves taking pawns") |
| `style.policy` | how the bot picks its move, default `engine` (normal search). See "Move policies" below |
| `style.luckChance`, `style.luckElo` | chance (0..1) that a move is one search at `luckElo` instead of the normal move: an occasional surprisingly good move |
| `style.diceChance` | `dice` only: how often the bot rolls (default 0.4) |
| `style.randomPromotionChance` | `pawn-first` only: chance to promote to a random piece instead of a queen |
| `style.missChance` | `limited-view` only: chance to miss a nearby piece (default 0.15) |
| `blurb` | short text shown in the Custom Bots menu |
| `calculates` | optional. Default: `true` for `engine` and `dice` bots, `false` for the others. When `false` the bot gets no thinking on the player's turn (nothing useful to prepare). Every search a bot does is limited to 5 seconds per move either way |
| `pause.chance`, `pause.minSeconds`, `pause.maxSeconds` | optional: chance that a move is preceded by waiting this long. Waiting only: it never changes how the bot calculates, and the bot's own clock cuts it short (1.5 s always stay on the clock) |
| `pause.untilClockLeftMinSeconds`, `...MaxSeconds`, `pause.missChance` | AFK style, timed games only: wait until this much is left on the bot's clock; `missChance` is the chance it never moves and loses on time. Without a clock the normal pause is used |
| `commentary.speakChance` | chance to comment on an ordinary event (big events such as checkmate always speak) |
| `commentary.quietPlies` | minimum number of moves between ordinary comments |
| `commentary.idle*Seconds` | how long the bot stays quiet before an unprompted "thinking" line |
| `abilities.creativeMode.chance`, `.minMoves` | Notch's Creative Mode: once per game place one extra pawn on the bot's own half (never giving check, never leaving its king in check). `minMoves` = own moves before it may be used, `chance` = chance per turn after that |
| `abilities.manhuntEscape.chance` | Dream's Manhunt Escape: once per game, while the bot's king is in check, chance to make two king moves in one turn (both legal, the first gives no check) |
| `abilities.teleport.chance`, `.minMoves` | Enderman's Teleport: once per game move one piece (not the king) to any empty square instead of making a move (never leaving its king in check, never giving check, never a pawn on a back rank). `minMoves` = own moves before it may be used (default 8), `chance` = chance per turn after that (default 0.15) |
| `abilities.explosion.chance`, `.minMoves` | Creeper's Explosion: once per game blow up one enemy piece (never the king) that touches one of the bot's own pieces, instead of moving (never leaving its king in check, never giving check, even by uncovering a line). `minMoves` default 6, `chance` default 0.2 |
| `abilities.summoning`, `.falseCheck`, `.falseIllegal`, `.advantageBar` | ChatGPT's cheating, all driven by the advantage bar (how much the opponent is winning, 0..1 from the static evaluation, full at six pawns). `summoning`: replacement queen/rook/bishop/knight/pawn (never more of a kind than the start) onto an empty square or onto an enemy piece it takes, chance 4% rising to 50% (30% to 80% while in check), at most 8 per game, never giving check, never leaving its own king in check, never a dead draw. `falseCheck`: after its move near the enemy king that is not check it says a `check` line anyway (60%). `falseIllegal`: calls a legal move of the human illegal (3% rising to 20%) so they must pick another one. `advantageBar` marks the profile. No numbers to set: they are constants in `ChatGptCheat` |
| `abilities.illegalMoves.kingChance`, `.bestChance` | Marloww's Illegal moves: every turn an illegal move with a piece other than the king (jumping, the wrong direction, onto its own pieces, anywhere on the board). Never takes a king, never leaves its own king in check, never stalemates or leaves a dead draw, never puts a pawn on a back rank; it may give check and so checkmate. The king always moves normally. No search. `kingChance` (default 0.2) = chance per turn to move the king (a legal move) instead; `bestChance` (default 0.4) = chance to take the best looking of 10 random candidates instead of a random one. Use `"style": {"policy": "random"}` so the rare turn with no illegal and no king move still gets a random legal move |
| `abilities.trading.chance`, `.minMoves` | Villager's Trading: after `minMoves` (default 4) own moves, each turn with chance `chance` (default 0.12) he offers a trade instead of a move ("your rook for his bishop", "your queen for two pawns", "your knight for absolutely nothing"; random and often lopsided). The player answers with the chat buttons or `/chess trade accept` / `decline`; on accept the player's piece and the pieces he offers leave the board (his turn), on decline or after 20 s he plays a normal move. Never a king, never leaves a king in check, never gives check, the opponent keeps a legal move, no dead draw. At most 4 offers per game; no offers when his clock has under 60 s left |
| `abilities.clutch.chance` | Dream's Clutch: chance per turn, when the bot is close to being checkmated (in check with at most 2 legal moves, or the opponent threatens a checkmate in one), to play the result of one search at the engine's maximum level instead of its normal search (default 0.5). Always legal, same 5 s limit |
| `abilities.speedrun` | Dream's Speedrun (put `{}`): while the bot's evaluation is -300 cp or worse (until it is above -100) a red boss bar timer shows, its moves are shown faster and faster (only the show-off delay shrinks, never the search) and it comments on every move |
| `abilities.arrowShot` | visual only: an arrow of particles and the skeleton shoot sound on every capture the bot makes (put `{}`; Skeleton) |
| `abilities.sniper.chance` | visual only, needs `arrowShot`: chance (default 0.5) that capturing a queen is a long sniper shot from high above |
| `abilities.captureBoom` | visual only: explosion particles and sound on every capture the bot makes (put `{}`) |
| `abilities.sonicBoom` | visual only: the vanilla sonic boom particle and sound on every capture the bot makes (put `{}`; Warden) |
| `abilities.sonicBoom` | visual only: the vanilla sonic boom particle and sound on every capture the bot makes (put `{}`; Warden) |
| `abilities.lightning` | harmless lightning around the board when one of `onEvents` is spoken, with this `chance` |
| `abilities.laser` | allows laser effects (used by `stalemateWrath`) |
| `abilities.stalemateWrath` | the hostile stalemate sequence; `kickMessage` replaces the leave message |

Play it from the `/chess` menu: Play a Bot > Custom Bots, or Add a bot in your lobby.

## Move policies

`style.policy` decides how a bot chooses its move. (`fading-memory` is ChatGPT's: each non-king piece is forgotten with chance `missChance` + 2.5% per capture + up to 20% as the opponent wins, max 60%; the engine searches what it still remembers and the result may be an illegal move that is then checked like Marloww's.) A policy only ever picks legal moves (or hands the move to the engine), and
none of it needs new code for a new bot.

| Policy | What the bot does | Used by |
|---|---|---|
| `engine` | normal search at its Elo (default) | Evil Levy, Villager, The Intern, Stockfish |
| `random` | a random legal move | Mr Random, Zombie |
| `king-only` | moves its king (castling too) whenever it can | The King |
| `pawn-first` | promotes if it can, else moves pawns (advanced ones more often) | The Pawn |
| `avoid-captures` | safest move: dislikes captures and leaving pieces attacked, likes retreating | The Coward |
| `copy-opponent` | mirrors your last move, else a similar move, else a normal move | The Copycat |
| `dice` | sometimes rolls: 1-3 a bad move, 4-5 normal, 6 a very strong move | The Gambler |
| `limited-view` | searches a board where it has not "heard" faraway opposing pieces | (Warden, no profile yet) |

Strength still comes only from `elo`; policies that never search ignore it (the number is then just a label). Add
`luckChance`/`luckElo` to any bot for a rare surprisingly good move.

## How the pieces fit (all shared by every bot)

* `engine/bot`: the chess engine. Plays by the rules and knows nothing about personalities. `RootBias` lets a
  style nudge move choice between near-equal moves; it cannot make an illegal or clearly bad move. `MovePolicy`
  decides how the move is chosen (see above).
* `bots/MoveClassifier` + `engine/bot/Analyzer`: judge each move (brilliant, great, book, best, good, inaccuracy,
  mistake, blunder, missed win, sacrifice) by comparing it with the engine's best.
* `bots/Commentator`: turns a judged move into at most one event, only if it really happened, and picks a line.
* `bots/BotMemory`: what a bot remembers within a game (comeback, cooldowns, muted).
* `bots/Abilities` and `mc/bots/BotFx`: named abilities. Lightning and lasers are visual only; the stalemate sequence only
  starts after the game is over. A rule-bending ability (so far Creative Mode, `engine/bot/CreativeMode`, and Manhunt Escape, `engine/bot/ManhuntEscape`, Teleport, `engine/bot/Teleport`, and Explosion, `engine/bot/Explosion`) is a named history entry with its own
  legality check in the engine, never a bypass of the normal move rules.
* `mc/bots/BotService`: sends chat as `<Name> message` and plays effects. No per-bot code.

A brand-new kind of ability (something that is not lightning, lasers or the stalemate sequence) is the only
thing that needs code: add an id to `Abilities`, handle it in `BotService`, and list it in the profile.

## Not available yet

* "Book move" means one of the first 10 moves that is about as good as the engine's best. There is no opening database.
