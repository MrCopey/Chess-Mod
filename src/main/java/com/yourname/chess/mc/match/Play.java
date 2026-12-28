package com.yourname.chess.mc.match;

import com.yourname.chess.engine.Color;
import com.yourname.chess.engine.Game;
import com.yourname.chess.engine.IllegalMoveException;
import com.yourname.chess.engine.Move;
import com.yourname.chess.engine.Piece;
import com.yourname.chess.engine.PieceType;
import com.yourname.chess.match.ChessMatch;
import com.yourname.chess.match.Overlay;
import com.yourname.chess.match.Overlay.Mark;
import com.yourname.chess.match.Premoves;
import com.yourname.chess.match.TimeControl;
import com.yourname.chess.match.TurnException;
import com.yourname.chess.mc.ChessMod;
import com.yourname.chess.mc.board.Board;
import com.yourname.chess.mc.board.ViewerLabels;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.core.BlockPos;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Everything a player sees and does while playing, without commands:
 * <ul>
 *   <li>right-click a piece to select it, right-click a highlighted square to move there;</li>
 *   <li>coloured squares sent only to the right people (selection and legal moves: just you;
 *       last move and check: everyone near the board);</li>
 *   <li>the action-bar line above the hotbar ("Your turn to move", "Wait for ...").</li>
 * </ul>
 *
 * <p>Highlights are fake block updates sent to individual players. Nothing in the world changes, so nobody
 * else can see them and a restart loses nothing. They only cover empty squares fully; on a square with a
 * piece they cover the margin ring around the piece, because the piece itself must not be touched.
 */
public final class Play {
    private Play() {}

    /** Players within this many blocks of a board get its public highlights. */
    private static final double VIEW_RANGE = 64;
    private static final int UPDATE_EVERY = 4;
    private static final int RESEND_EVERY = 60;
    private static final int ACTIONBAR_EVERY = 20;

    /**
     * Extra block-interaction reach while you are playing near your board. 59.5 on top of the normal 4.5
     * gives 64, the most the game allows. Past that, right-clicking while holding any item still works
     * (see onAirClick): the client sends nothing for an empty hand aimed at something out of reach.
     */
    private static final double PLAY_REACH_BONUS = 59.5;
    private static final Identifier REACH_ID = Identifier.fromNamespaceAndPath("chess", "play_reach");

    private record Selection(int room, int square) {}

    private record Shown(Mark mark, boolean occupied) {}

    private static final Map<UUID, Selection> selections = new HashMap<>();
    /** player -> room -> square -> what was last sent. */
    private static final Map<UUID, Map<Integer, Map<Integer, Shown>>> shown = new HashMap<>();
    /** player -> room -> whether the black-side labels (true) or white-side labels (false) were sent. */
    private static final Map<UUID, Map<Integer, LabelState>> labelsShown = new HashMap<>();

    /** Which labels were sent, and to which player object / dimension (a respawn or dimension change wipes them client-side). */
    private record LabelState(ServerPlayer player, ServerLevel level, Board board, boolean black) {}

    private static final Map<Mark, Block> COLOURS = new EnumMap<>(Mark.class);

    static {
        COLOURS.put(Mark.SELECTED, Blocks.LIGHT_BLUE_CONCRETE);
        COLOURS.put(Mark.MOVE, Blocks.LIME_CONCRETE);
        COLOURS.put(Mark.PREMOVE, Blocks.PURPLE_CONCRETE);
        COLOURS.put(Mark.CAPTURE, Blocks.RED_CONCRETE);
        COLOURS.put(Mark.CHECK, Blocks.RED_CONCRETE);
        COLOURS.put(Mark.LAST_FROM, Blocks.YELLOW_CONCRETE);
        COLOURS.put(Mark.LAST_TO, Blocks.ORANGE_CONCRETE);
    }

    /** The square this player has selected in the given match, if any. */
    public static java.util.OptionalInt selectedSquare(UUID player, int room) {
        Selection sel = selections.get(player);
        return sel != null && sel.room() == room ? java.util.OptionalInt.of(sel.square()) : java.util.OptionalInt.empty();
    }

    /**
     * A player disconnected: drop what was shown to them. Nothing is sent (their connection is closing); when
     * they come back, the next tick sees no record and sends their highlights and labels afresh, and
     * {@code updateReach} gives the long reach back.
     */
    public static void playerLeft(UUID id) {
        selections.remove(id);
        shown.remove(id);
        labelsShown.remove(id);
    }

    public static void forget() {
        selections.clear();
        shown.clear();
        labelsShown.clear();
        ViewerLabels.forget();
    }

    // ---------------------------------------------------------------- clicking

    /**
     * Handles a right-click on a block. Returns true when the click was inside a board that has a match
     * (the caller then cancels the normal block interaction).
     */
    public static boolean onClick(ServerPlayer player, BlockPos pos, InteractionHand hand) {
        MatchManager mm = ChessMod.matches();
        if (mm == null || !(player.level() instanceof ServerLevel level)) return false;
        String dim = level.dimension().identifier().toString();
        MatchRoom room = null;
        for (MatchRoom r : mm.all()) {
            if (r.board.contains(dim, pos)) {
                room = r;
                break;
            }
        }
        if (room == null) return false;

        // A right-click arrives once per hand. Only the main hand does anything; handling the off hand too
        // would select a piece and then immediately un-select it again (looking like "nothing happened").
        if (hand != InteractionHand.MAIN_HAND) return true;

        UUID id = player.getUUID();
        PromotionChoice.cancel(player); // clicking the board again abandons a waiting promotion choice
        ChessMatch match = room.match;
        if (match.phase() != ChessMatch.Phase.ACTIVE) {
            bar(player, match.phase() == ChessMatch.Phase.FINISHED ? "This match is finished." : "The match has not started.");
            return true;
        }
        Optional<Color> mine = match.colorOf(id);
        if (mine.isEmpty()) {
            bar(player, "You are not playing in this match.");
            return true;
        }
        Optional<ChessMatch.Turn> turn = match.currentTurn();
        if (turn.isEmpty() || !turn.get().player().equals(id)) {
            if (turn.isPresent() && !match.isPaused()) return premoveClick(player, mm, room, pos, mine.get());
            selections.remove(id);
            bar(player, turn.isPresent() ? "Wait for " + room.nameOf(turn.get().player()) + " to move." : "Not your turn.");
            return true;
        }

        int sq = room.board.squareAt(pos);
        Game game = match.game();
        Selection sel = selections.get(id);

        if (sq < 0) {
            selections.remove(id);
            return true;
        }

        // Second click on a legal target: play the move.
        if (sel != null && sel.room() == room.number && sq != sel.square()) {
            boolean promoting = game.needsPromotion(sel.square(), sq);
            Optional<Move> legal = game.findLegal(sel.square(), sq, promoting ? PieceType.QUEEN : null);
            if (legal.isPresent()) {
                selections.remove(id);
                if (promoting) {
                    // Do not play it yet: the player picks the piece with one of four items (see PromotionChoice).
                    PromotionChoice.begin(player, room, sel.square(), sq);
                    return true;
                }
                try {
                    mm.applyMove(room, id, sel.square(), sq, legal.get().promotion());
                } catch (TurnException | IllegalMoveException e) {
                    bar(player, e.getMessage());
                }
                return true;
            }
        }

        // Otherwise: select one of your own pieces, or clear the selection.
        Piece piece = game.position().pieceAt(sq);
        if (piece != null && piece.color() == turn.get().color() && !game.legalMovesFrom(sq).isEmpty()) {
            if (sel != null && sel.room() == room.number && sel.square() == sq) {
                selections.remove(id);
            } else {
                selections.put(id, new Selection(room.number, sq));
            }
        } else {
            selections.remove(id);
            if (piece != null && piece.color() == turn.get().color()) {
                bar(player, game.mode() == com.yourname.chess.engine.GameMode.GIVEAWAY && mustCapture(game)
                        ? "You must capture. Pieces that can capture are the only ones you can move."
                        : "That piece has no legal moves.");
            }
        }
        return true;
    }

    /** True when the side to move has a capture available (so in Giveaway every legal move is a capture). */
    private static boolean mustCapture(Game game) {
        for (Move m : game.legalMoves()) {
            if (game.position().capturedPiece(m) != null) return true;
        }
        return false;
    }

    /**
     * A right-click while it is NOT your turn: queue a premove. First click selects one of your pieces (as it will stand
     * after the moves already queued), second click on one of its pattern squares queues the move. See {@link Premoves}.
     */
    private static boolean premoveClick(ServerPlayer player, MatchManager mm, MatchRoom room, BlockPos pos, Color mine) {
        UUID id = player.getUUID();
        int sq = room.board.squareAt(pos);
        if (sq < 0) {
            selections.remove(id);
            return true;
        }
        Premoves pm = mm.premoves();
        Piece[] board = Premoves.virtualBoard(room.match.game().position(), pm.queue(room.number, id));
        Selection sel = selections.get(id);

        if (sel != null && sel.room() == room.number && sq != sel.square()
                && Premoves.targets(board, mine, sel.square(), castlingAllowed(room)).contains(sq)) {
            pm.add(room.number, id, sel.square(), sq);
            selections.remove(id);
            int n = pm.queue(room.number, id).size();
            bar(player, "Premove queued (" + n + ")  |  left-click the board to cancel");
            return true;
        }

        Piece piece = board[sq];
        if (piece != null && piece.color() == mine && !Premoves.targets(board, mine, sq, castlingAllowed(room)).isEmpty()) {
            if (sel != null && sel.room() == room.number && sel.square() == sq) selections.remove(id);
            else selections.put(id, new Selection(room.number, sq));
        } else {
            selections.remove(id);
        }
        return true;
    }

    /** Castling exists only in standard chess (and Crazy House / Atomic); Giveaway has none, so no castling premove target. */
    private static boolean castlingAllowed(MatchRoom room) {
        return room.match.mode() != com.yourname.chess.engine.GameMode.GIVEAWAY;
    }

    /**
     * A left-click on a board block cancels all of this player's premoves in that match (and drops a selection).
     * The click itself is cancelled by {@code BoardProtection}. A left-click on empty air sends nothing to the server.
     */
    public static void onAttack(ServerPlayer player, BlockPos pos) {
        MatchManager mm = ChessMod.matches();
        if (mm == null || !(player.level() instanceof ServerLevel level)) return;
        String dim = level.dimension().identifier().toString();
        for (MatchRoom r : mm.all()) {
            if (!r.board.contains(dim, pos)) continue;
            UUID id = player.getUUID();
            if (mm.premoves().clear(r.number, id)) {
                selections.remove(id);
                bar(player, "Premoves cancelled.");
            }
            return;
        }
    }

    /** How far a right-click on empty air can reach along your line of sight, in blocks. */
    private static final double LOOK_RANGE = 192;

    /**
     * Handles a right-click that hit no block within normal reach (the client then sends a plain "use item"):
     * looks along the player's line of sight for a board block and treats it as a click there. This is what
     * lets you play from anywhere you can see the board. Only players in a match are affected, so bows,
     * pearls and food keep working for everyone else. Returns true when the click was used.
     */
    public static boolean onAirClick(ServerPlayer player, InteractionHand hand) {
        MatchManager mm = ChessMod.matches();
        if (mm == null || mm.roomOf(player.getUUID()).isEmpty()) return false;
        HitResult hit = player.pick(LOOK_RANGE, 1.0f, false);
        if (hit.getType() != HitResult.Type.BLOCK) return false;
        return onClick(player, ((BlockHitResult) hit).getBlockPos(), hand);
    }

    static void bar(ServerPlayer player, String text) {
        player.displayClientMessage(Component.literal(text), true);
    }

    private static void bar(ServerPlayer player, Component text) {
        player.displayClientMessage(text, true);
    }

    // ---------------------------------------------------------------- per-tick work

    public static void tick(MinecraftServer server) {
        MatchManager mm = ChessMod.matches();
        if (mm == null) return;
        long now = server.getTickCount();
        boolean doBlocks = now % UPDATE_EVERY == 0;
        boolean slowBar = now % ACTIONBAR_EVERY == 0;
        // While a clock is under 20 seconds it shows tenths, so its action bar updates ten times a second.
        boolean fastBar = !slowBar && now % 2 == 0 && anyClockUrgent(mm);
        boolean doBar = slowBar || fastBar;
        if (!doBlocks && !doBar) return;

        boolean fullResend = now % RESEND_EVERY == 0;
        Set<UUID> online = new HashSet<>();

        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            UUID id = player.getUUID();
            online.add(id);
            if (!(player.level() instanceof ServerLevel level)) continue;
            String dim = level.dimension().identifier().toString();

            Selection sel = selections.get(id);
            if (sel != null && !selectionStillValid(mm, id, sel)) {
                selections.remove(id);
                sel = null;
            }

            if (doBar) {
                actionBar(mm, player, now, fastBar);
                if (slowBar) updateReach(mm, player);
            }
            if (doBlocks) {
                Set<Integer> seen = new HashSet<>();
                for (MatchRoom room : mm.all()) {
                    Board b = room.board;
                    if (!b.dimension.equals(dim) || !near(player, b)) continue;
                    seen.add(room.number);
                    Integer selectedSq = sel != null && sel.room() == room.number ? sel.square() : null;
                    updateHighlights(player, level, room, selectedSq, fullResend);
                    updateLabels(player, level, room);
                }
                // Rooms that are gone or out of range: forget them (their real blocks come back with the board).
                Map<Integer, Map<Integer, Shown>> perRoom = shown.get(id);
                if (perRoom != null) {
                    for (Integer roomNumber : new ArrayList<>(perRoom.keySet())) {
                        if (seen.contains(roomNumber)) continue;
                        MatchRoom room = mm.get(roomNumber).orElse(null);
                        if (room != null && room.board.dimension.equals(dim)) {
                            restoreAll(player, level, room, perRoom.get(roomNumber));
                        }
                        perRoom.remove(roomNumber);
                    }
                }
                Map<Integer, LabelState> labelRooms = labelsShown.get(id);
                if (labelRooms != null) {
                    for (Integer roomNumber : new ArrayList<>(labelRooms.keySet())) {
                        if (seen.contains(roomNumber)) continue;
                        LabelState st = labelRooms.remove(roomNumber);
                        ViewerLabels.hide(player, st.board(), st.black());
                    }
                }
            }
        }
        if (doBlocks) {
            shown.keySet().retainAll(online);
            labelsShown.keySet().retainAll(online);
            selections.keySet().retainAll(online);
        }
    }

    private static boolean selectionStillValid(MatchManager mm, UUID id, Selection sel) {
        MatchRoom room = mm.get(sel.room()).orElse(null);
        if (room == null || room.match.phase() != ChessMatch.Phase.ACTIVE) return false;
        Optional<ChessMatch.Turn> turn = room.match.currentTurn();
        if (turn.isEmpty()) return false;
        if (!turn.get().player().equals(id)) {
            // Not your turn: a selection is a premove selection, on the board as it will be after your queued moves.
            Optional<Color> mine = room.match.colorOf(id);
            if (mine.isEmpty() || room.match.isPaused()) return false;
            Piece[] board = Premoves.virtualBoard(room.match.game().position(), mm.premoves().queue(room.number, id));
            return board[sel.square()] != null && board[sel.square()].color() == mine.get();
        }
        Piece p = room.match.game().position().pieceAt(sel.square());
        return p != null && p.color() == turn.get().color();
    }

    private static boolean near(ServerPlayer player, Board b) {
        double cx = b.min.getX() + b.size() / 2.0;
        double cz = b.min.getZ() + b.size() / 2.0;
        double range = VIEW_RANGE + b.size() / 2.0;
        double dx = player.getX() - cx;
        double dz = player.getZ() - cz;
        return dx * dx + dz * dz <= range * range;
    }

    // ---------------------------------------------------------------- action bar

    private static boolean anyClockUrgent(MatchManager mm) {
        for (MatchRoom room : mm.all()) {
            if (mm.clockUrgent(room)) return true;
        }
        return false;
    }

    /**
     * One part of the clock line, for example "You 4:32". Grey normally, red under 20 seconds (with tenths).
     */
    private static Component clockPart(String label, long ms) {
        return Component.literal(label + " " + TimeControl.format(ms))
                .withStyle(ms < TimeControl.URGENT_MS ? ChatFormatting.RED : ChatFormatting.GRAY);
    }

    /**
     * Both clocks on one line: "You 4:32 | Opp 3:58" for someone playing (their own side first), or
     * "White 4:32 | Black 3:58" for a bystander ({@code mine} null). Returns null for a match without a clock.
     */
    private static MutableComponent clockLine(MatchRoom room, Color mine) {
        if (room.match.clock() == null) return null;
        long now = MatchManager.nowMs();
        Color first = mine != null ? mine : Color.WHITE;
        String firstLabel = mine != null ? "You" : "White";
        String secondLabel = mine != null ? "Opp" : "Black";
        return Component.empty()
                .append(clockPart(firstLabel, room.match.remainingMs(first, now)))
                .append(Component.literal(" | ").withStyle(ChatFormatting.DARK_GRAY))
                .append(clockPart(secondLabel, room.match.remainingMs(first.opposite(), now)));
    }

    /** Someone who is not playing but stands near a timed, running board sees both clocks. */
    private static void watchBar(MatchManager mm, ServerPlayer player, boolean onlyUrgent) {
        if (!(player.level() instanceof ServerLevel level)) return;
        String dim = level.dimension().identifier().toString();
        for (MatchRoom room : mm.all()) {
            if (room.match.clock() == null || room.match.phase() != ChessMatch.Phase.ACTIVE) continue;
            if (!room.board.dimension.equals(dim) || !near(player, room.board)) continue;
            if (onlyUrgent && !mm.clockUrgent(room)) continue;
            MutableComponent line = clockLine(room, null);
            if (line != null) bar(player, line);
            return;
        }
    }

    private static void actionBar(MatchManager mm, ServerPlayer player, long now, boolean onlyUrgent) {
        Optional<MatchRoom> found = mm.roomOf(player.getUUID());
        if (found.isEmpty()) {
            watchBar(mm, player, onlyUrgent);
            return;
        }
        MatchRoom room = found.get();
        if (onlyUrgent && !mm.clockUrgent(room)) return; // the fast update is only for clocks showing tenths
        ChessMatch match = room.match;
        UUID id = player.getUUID();
        String text;
        switch (match.phase()) {
            case LOBBY -> text = "Waiting for the match to start";
            case FINISHED -> {
                text = mm.resultText(room);
                if (room.cleanupTick >= 0) {
                    long secs = Math.max(0, (room.cleanupTick - now) / 20);
                    text += "  |  Board clears in " + secs + "s (/chess keep)";
                }
            }
            default -> {
                if (match.isPaused()) {
                    String who = room.waitingFor != null ? room.nameOf(room.waitingFor) : "a player";
                    text = "Paused: " + who + " is offline"
                            + (room.removalTicksLeft >= 0
                            ? "  |  removed in " + (room.removalTicksLeft / 20) + "s" : "");
                } else {
                    Optional<ChessMatch.Turn> turn = match.currentTurn();
                    boolean check = match.game().inCheck();
                    boolean forced = match.mode() == com.yourname.chess.engine.GameMode.GIVEAWAY && mustCapture(match.game());
                    if (turn.isPresent() && turn.get().player().equals(id)) {
                        text = "Your turn to move" + (check ? "  |  You are in CHECK!" : "")
                                + (forced ? "  |  You must capture!" : "");
                    } else if (turn.isPresent()) {
                        text = "Wait for " + room.nameOf(turn.get().player()) + " to move"
                                + (check ? "  |  Check!" : "");
                    } else {
                        text = "";
                    }
                }
            }
        }
        if (text.isEmpty()) return;
        if (match.mode() == com.yourname.chess.engine.GameMode.CRAZYHOUSE && match.phase() == ChessMatch.Phase.ACTIVE) {
            text += "  |  " + pocketLine(match.game(), match.colorOf(id).orElse(null));
        }
        // A timed match shows its clocks in front of the usual text, in the same single action-bar line.
        MutableComponent clocks = match.phase() == ChessMatch.Phase.ACTIVE
                ? clockLine(room, match.colorOf(id).orElse(null)) : null;
        if (clocks != null) bar(player, clocks.append(Component.literal("   " + text)));
        else bar(player, text);
    }

    /** "Pocket: You P2 N1, Opp -" (or "White ... Black ..." for a bystander): what each side can drop. */
    private static String pocketLine(Game game, Color mine) {
        Color first = mine != null ? mine : Color.WHITE;
        return "Pocket: " + (mine != null ? "You " : "White ") + pocketText(game, first)
                + ", " + (mine != null ? "Opp " : "Black ") + pocketText(game, first.opposite());
    }

    private static String pocketText(Game game, Color side) {
        StringBuilder sb = new StringBuilder();
        for (PieceType t : com.yourname.chess.engine.variant.Crazyhouse.POCKET_TYPES) {
            int n = game.pocket(side, t);
            if (n > 0) sb.append(sb.length() > 0 ? " " : "").append(Character.toUpperCase(t.letter())).append(n);
        }
        return sb.length() == 0 ? "-" : sb.toString();
    }

    // ---------------------------------------------------------------- reach

    /** True while this player is playing in an active match and is near its board. */
    private static boolean playingNearBoard(MatchManager mm, ServerPlayer player) {
        Optional<MatchRoom> found = mm.roomOf(player.getUUID());
        if (found.isEmpty() || !(player.level() instanceof ServerLevel level)) return false;
        MatchRoom room = found.get();
        return room.match.phase() == ChessMatch.Phase.ACTIVE
                && room.match.colorOf(player.getUUID()).isPresent()
                && room.board.dimension.equals(level.dimension().identifier().toString())
                && near(player, room.board);
    }

    /** Long reach while you are playing near your board; it goes away afterwards. */
    private static void updateReach(MatchManager mm, ServerPlayer player) {
        boolean want = playingNearBoard(mm, player);
        AttributeInstance reach = player.getAttribute(Attributes.BLOCK_INTERACTION_RANGE);
        if (reach != null) {
            boolean has = reach.getModifier(REACH_ID) != null;
            if (want && !has) {
                // Transient: never saved with the player, so it cannot get stuck if the mod is removed.
                reach.addOrUpdateTransientModifier(
                        new AttributeModifier(REACH_ID, PLAY_REACH_BONUS, AttributeModifier.Operation.ADD_VALUE));
            } else if (!want && has) {
                reach.removeModifier(REACH_ID);
            }
        }
    }

    // ---------------------------------------------------------------- coordinate labels

    /**
     * Sends this player the A-H / 1-8 labels for their own side of the board (white's side for spectators).
     * The opponent's side stays clean for you, and your side stays clean for them.
     */
    private static void updateLabels(ServerPlayer player, ServerLevel level, MatchRoom room) {
        boolean black = room.match.colorOf(player.getUUID()).orElse(Color.WHITE) == Color.BLACK;
        Map<Integer, LabelState> perRoom = labelsShown.computeIfAbsent(player.getUUID(), k -> new HashMap<>());
        LabelState before = perRoom.get(room.number);
        // Sent once, then left alone: re-sending would make the labels blink. Only re-send when the player
        // switched side, respawned (new player object) or changed dimension.
        if (before != null && before.player() == player && before.level() == level && before.black() == black) return;
        if (before != null && before.player() == player && before.level() == level) {
            ViewerLabels.hide(player, before.board(), before.black());
        }
        ViewerLabels.show(player, level, room.board, black);
        perRoom.put(room.number, new LabelState(player, level, room.board, black));
    }

    /**
     * Called when a board is removed (by command or by the automatic clean-up after a finished match):
     * takes its labels away from every player who was shown them, right away.
     */
    public static void boardRemoved(Board board) {
        for (Map<Integer, LabelState> perRoom : labelsShown.values()) {
            perRoom.values().removeIf(st -> {
                if (st.board() != board) return false;
                ViewerLabels.hide(st.player(), board, st.black());
                return true;
            });
        }
        ViewerLabels.drop(board);
    }

    // ---------------------------------------------------------------- highlights

    private static void updateHighlights(ServerPlayer player, ServerLevel level, MatchRoom room,
                                         Integer selectedSq, boolean fullResend) {
        Board board = room.board;
        Map<Integer, Mark> plan = planFor(player, room, selectedSq);
        Map<Integer, Shown> last = shown
                .computeIfAbsent(player.getUUID(), k -> new HashMap<>())
                .computeIfAbsent(room.number, k -> new HashMap<>());

        Set<Integer> squares = new HashSet<>(plan.keySet());
        squares.addAll(last.keySet());
        for (int sq : squares) {
            Mark want = plan.get(sq);
            Shown before = last.get(sq);
            Shown now = want == null ? null : new Shown(want, board.isOccupied(sq));
            if (now == null && before == null) continue;
            boolean changed = (now == null) != (before == null) || (now != null && !now.equals(before));
            if (!changed && !(fullResend && now != null)) continue;

            if (changed && before != null) restoreSquare(player, level, board, sq, before.occupied());
            if (now != null) paint(player, board, sq, now);
            if (now == null) last.remove(sq);
            else last.put(sq, now);
        }
    }

    /** The marks this player should see: normal ones on your turn, premove ones (queue and selection) while you wait. */
    private static Map<Integer, Mark> planFor(ServerPlayer player, MatchRoom room, Integer selectedSq) {
        UUID id = player.getUUID();
        ChessMatch match = room.match;
        Optional<ChessMatch.Turn> turn = match.currentTurn();
        Optional<Color> mine = match.colorOf(id);
        MatchManager mm = ChessMod.matches();
        boolean waiting = mm != null && mine.isPresent() && match.phase() == ChessMatch.Phase.ACTIVE
                && turn.isPresent() && !turn.get().player().equals(id);
        if (!waiting) {
            // Crazy House: holding a pocket item on your turn lights up where it may be dropped.
            List<Integer> drops = match.phase() == ChessMatch.Phase.ACTIVE && turn.isPresent() && mine.isPresent()
                    && turn.get().player().equals(id) ? DropItems.heldDropSquares(player, match.game()) : List.of();
            if (!drops.isEmpty()) return Overlay.planDrops(match.game(), drops);
            return Overlay.plan(match.game(), selectedSq);
        }
        List<Premoves.Queued> queue = mm.premoves().queue(room.number, id);
        if (queue.isEmpty() && selectedSq == null) return Overlay.plan(match.game(), null);
        Piece[] board = Premoves.virtualBoard(match.game().position(), queue);
        Set<Integer> targets = selectedSq != null ? Premoves.targets(board, mine.get(), selectedSq, castlingAllowed(room)) : Set.of();
        List<Integer> queued = new ArrayList<>();
        for (Premoves.Queued q : queue) {
            queued.add(q.from());
            queued.add(q.to());
        }
        return Overlay.planPremove(match.game(), selectedSq, targets, queued);
    }

    private static void restoreAll(ServerPlayer player, ServerLevel level, MatchRoom room, Map<Integer, Shown> map) {
        if (map == null) return;
        for (Map.Entry<Integer, Shown> e : map.entrySet()) {
            restoreSquare(player, level, room.board, e.getKey(), e.getValue().occupied());
        }
    }

    private static void paint(ServerPlayer player, Board board, int sq, Shown shown) {
        BlockState state = COLOURS.get(shown.mark()).defaultBlockState();
        for (BlockPos p : blocksOf(board, sq, shown.occupied())) {
            player.connection.send(new ClientboundBlockUpdatePacket(p, state));
        }
    }

    private static void restoreSquare(ServerPlayer player, ServerLevel level, Board board, int sq, boolean occupied) {
        for (BlockPos p : blocksOf(board, sq, occupied)) {
            player.connection.send(new ClientboundBlockUpdatePacket(p, level.getBlockState(p)));
        }
    }

    /**
     * The floor blocks of a square that get coloured: the whole square when it is empty, otherwise only the
     * margin ring around the 7x7 piece (so the piece's own blocks are never covered).
     */
    private static List<BlockPos> blocksOf(Board board, int sq, boolean occupied) {
        int size = board.squareSize;
        int margin = occupied ? Math.max(0, (size - 7) / 2) : 0;
        BlockPos origin = board.squareMin(sq);
        List<BlockPos> out = new ArrayList<>();
        for (int dx = 0; dx < size; dx++) {
            for (int dz = 0; dz < size; dz++) {
                boolean inner = dx >= margin && dx < size - margin && dz >= margin && dz < size - margin;
                if (occupied && margin > 0 && inner) continue;
                out.add(origin.offset(dx, 0, dz));
            }
        }
        return out;
    }
}
