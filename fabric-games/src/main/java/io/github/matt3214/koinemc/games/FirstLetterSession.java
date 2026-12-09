package io.github.matt3214.koinemc.games;

import java.util.*;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.BossEvent;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * First-letter mode. Each round calls a random Greek letter; players race to stand on a
 * block whose Koine name begins with it. First finder scores 3, second 2, the rest 1.
 */
public final class FirstLetterSession extends Session {
    static final int PAUSE_TICKS = 60;
    static final int SCAN_RADIUS = 20;
    static final int[] POINTS = {3, 2};

    private final int rounds;
    private final int roundTicks;
    private final ServerBossEvent bar = new ServerBossEvent(Component.empty(), BossEvent.BossBarColor.YELLOW, BossEvent.BossBarOverlay.PROGRESS);
    private final Set<UUID> found = new HashSet<>();
    private final Set<Block> nearby = new HashSet<>();

    private int round = 0;
    private char letter = 0;
    private int ticksLeft = 0;
    private int pauseLeft = 40;
    private boolean inRound = false;

    FirstLetterSession(MinecraftServer server, int rounds, int seconds) {
        super(server);
        this.rounds = rounds;
        this.roundTicks = seconds * 20;
    }

    @Override
    public void start() {
        broadcast(Msg.t("koinegames.firstletter.start",
            "Ἄρχεται ὁ ἀγὼν τῶν γραμμάτων. Στῆθι ἐπὶ κύβου οὗ τὸ ὄνομα ἄρχεται ἀπὸ τοῦ δοθέντος γράμματος.")
            .withStyle(ChatFormatting.GOLD));
    }

    @Override
    public void stop() {
        bar.removeAllPlayers();
        super.stop();
    }

    @Override
    public void skip() {
        if (inRound) ticksLeft = 1;
    }

    @Override
    public void tick() {
        if (finished()) return;
        if (!inRound) {
            if (--pauseLeft > 0) return;
            if (round >= rounds) { bar.removeAllPlayers(); finish(); return; }
            beginRound();
            return;
        }

        List<ServerPlayer> active = activePlayers();
        for (ServerPlayer p : active) checkPlayer(p);

        ticksLeft--;
        bar.setProgress(Math.max(0f, ticksLeft / (float) roundTicks));
        if (ticksLeft == 5 * 20) bar.setColor(BossEvent.BossBarColor.RED);
        List<ServerPlayer> searching = new ArrayList<>();
        for (ServerPlayer p : active) if (!found.contains(p.getUUID())) searching.add(p);
        String upper = String.valueOf(GreekLetters.upper(letter));
        countdown(ticksLeft, searching, Component.literal(upper + " " + letter).withStyle(ChatFormatting.GOLD), null);

        boolean everyone = !active.isEmpty() && active.stream().allMatch(p -> found.contains(p.getUUID()));
        if (ticksLeft <= 0 || everyone) endRound();
    }

    private void beginRound() {
        round++;
        found.clear();
        enrolOnlinePlayers();
        letter = chooseLetter();
        KoineGames.LOG.info("Koine Games: round {}/{}, letter {}", round, rounds, GreekLetters.upper(letter));
        ticksLeft = roundTicks;
        inRound = true;

        String upper = String.valueOf(GreekLetters.upper(letter));
        bar.setName(Msg.t("koinegames.firstletter.bar", "Ζήτει κύβον ἀπὸ τοῦ %1$s ἀρχόμενον (%2$s/%3$s)", upper, round, rounds));
        bar.setColor(BossEvent.BossBarColor.YELLOW);
        bar.setProgress(1f);
        Component title = Component.literal(upper + " " + letter).withStyle(ChatFormatting.GOLD);
        Component subtitle = Component.literal(GreekLetters.name(letter)).withStyle(ChatFormatting.YELLOW);
        for (ServerPlayer p : activePlayers()) {
            bar.addPlayer(p);
            title(p, title, subtitle, 5, 40, 10);
            sound(p, SoundEvents.NOTE_BLOCK_BELL.value(), 1.0f);
        }
    }

    private void checkPlayer(ServerPlayer p) {
        List<Block> under = standingOn(p);
        if (under.isEmpty()) return;
        // A thin cover (snow layer, carpet) and the block beneath both count.
        Block shown = under.get(0);
        // Any word of the name counts: Πλίνθοι ἐσχατίου λίθου is good for Π, Ε and Λ.
        for (Block b : under) if (BlockNames.hasLetter(b, letter)) { shown = b; break; }
        boolean match = BlockNames.hasLetter(shown, letter);
        UUID id = p.getUUID();
        if (found.contains(id) || !match) {
            // Always show what you're standing on: free vocabulary while you search.
            if (BlockNames.greek(shown) != null)
                actionBar(p, BlockNames.component(shown).copy().withStyle(match ? ChatFormatting.GREEN : ChatFormatting.GRAY));
            return;
        }
        int place = found.size();
        int pts = place < POINTS.length ? POINTS[place] : 1;
        found.add(id);
        addPoints(p, pts);
        actionBar(p, Msg.t("koinegames.firstletter.found", "Εὖγε! %1$s (+%2$s)", BlockNames.component(shown), pts)
            .withStyle(ChatFormatting.GREEN));
        sound(p, SoundEvents.PLAYER_LEVELUP, 1.4f);
        foundTitle(p, Component.empty().append(BlockNames.component(shown)).append(Component.literal("  +" + pts).withStyle(ChatFormatting.YELLOW)));
        broadcast(Msg.t("koinegames.firstletter.found_by", "%1$s εὗρεν· %2$s", p.getDisplayName(), BlockNames.component(shown))
            .withStyle(ChatFormatting.GREEN));
    }

    /**
     * The blocks a player stands on: a thin named block in their feet space (carpet, snow
     * layer, pressure plate, rail, flowers) first, then the block supporting their feet.
     */
    static List<Block> standingOn(ServerPlayer p) {
        if (!p.onGround()) return List.of();
        ServerLevel level = p.level();
        List<Block> out = new ArrayList<>(2);
        BlockState feet = level.getBlockState(p.blockPosition());
        if (!feet.isAir() && BlockNames.letter(feet.getBlock()) != 0) out.add(feet.getBlock());
        BlockState below = level.getBlockState(p.getOnPos());
        if (!below.isAir() && !out.contains(below.getBlock())) out.add(below.getBlock());
        return out;
    }

    private void endRound() {
        inRound = false;
        pauseLeft = PAUSE_TICKS;
        bar.removeAllPlayers();
        for (ServerPlayer p : activePlayers()) {
            if (!found.contains(p.getUUID()))
                p.sendSystemMessage(Msg.t("koinegames.firstletter.missed", "Ἐπαύσατο ὁ χρόνος· οὐχ εὗρες.").withStyle(ChatFormatting.RED));
        }
        // Teach a few more words for the letter, nearby blocks first.
        List<Block> examples = new ArrayList<>();
        List<Block> close = new ArrayList<>();
        for (Block b : nearby) if (BlockNames.hasLetter(b, letter)) close.add(b);
        Collections.shuffle(close, random);
        for (Block b : close) if (examples.size() < 3) examples.add(b);
        List<Block> all = new ArrayList<>(BlockNames.blocksFor(letter));
        Collections.shuffle(all, random);
        for (Block b : all) { if (examples.size() >= 5) break; if (!examples.contains(b)) examples.add(b); }
        MutableComponent list = Component.empty();
        for (int i = 0; i < examples.size(); i++) {
            if (i > 0) list.append(Component.literal(", "));
            list.append(BlockNames.component(examples.get(i)));
        }
        broadcast(Msg.t("koinegames.firstletter.examples", "Ἐξῆν καὶ ταῦτα: %s", list).withStyle(ChatFormatting.AQUA));
        broadcast(scoreLine());
    }

    /**
     * Picks a letter every player can reach: scans the ground around each player and keeps
     * letters with a matching block near all of them, so the game works in any terrain.
     * Falls back to letters with plenty of blocks in the game.
     */
    private char chooseLetter() {
        nearby.clear();
        Set<Character> common = null;
        for (ServerPlayer p : activePlayers()) {
            Set<Block> blocks = scan(p);
            nearby.addAll(blocks);
            Set<Character> mine = new HashSet<>();
            for (Block b : blocks) mine.addAll(BlockNames.lettersOf(b));
            mine.remove((char) 0);
            if (common == null) common = mine; else common.retainAll(mine);
        }
        List<Character> pool = new ArrayList<>(common == null ? Set.of() : common);
        if (pool.size() > 1) pool.remove((Character) letter);
        if (pool.isEmpty()) {
            pool = new ArrayList<>(BlockNames.letters(4));
            if (pool.size() > 1) pool.remove((Character) letter);
        }
        return pool.get(random.nextInt(pool.size()));
    }

    /** Named blocks within reach that a player could stand on or in. */
    private static Set<Block> scan(ServerPlayer p) {
        Set<Block> out = new HashSet<>();
        ServerLevel level = p.level();
        BlockPos c = p.blockPosition();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        BlockPos.MutableBlockPos above = new BlockPos.MutableBlockPos();
        for (int dx = -SCAN_RADIUS; dx <= SCAN_RADIUS; dx++)
            for (int dz = -SCAN_RADIUS; dz <= SCAN_RADIUS; dz++)
                for (int dy = -6; dy <= 4; dy++) {
                    pos.set(c.getX() + dx, c.getY() + dy, c.getZ() + dz);
                    BlockState s = level.getBlockState(pos);
                    if (s.isAir() || BlockNames.letter(s.getBlock()) == 0) continue;
                    above.set(pos.getX(), pos.getY() + 1, pos.getZ());
                    if (s.getCollisionShape(level, pos).isEmpty()
                        || level.getBlockState(above).getCollisionShape(level, above).isEmpty())
                        out.add(s.getBlock());
                }
        return out;
    }
}
