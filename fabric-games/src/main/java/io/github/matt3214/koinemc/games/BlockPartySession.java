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
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

/**
 * Block Party. Five floors hang in the sky, one above the other, each a random patchwork
 * of 5-10 kinds of block. A category is called in Koine (a colour, a material or a
 * quality, sorted offline by Jev); when time runs out every block that doesn't fit
 * vanishes on every floor, and anyone not on a fitting block falls, maybe through several
 * floors. Each round you score the number of the floor you're on (top = 5). Fall below
 * the bottom floor and you're out. Rounds speed up; last one standing wins.
 */
public final class BlockPartySession extends Session {
    static final int LAYERS = 5;
    static final int SPACING = 6;
    static final int SIZE = 24;
    static final int TILE = 3;
    static final int REBUILD_TICKS = 50;
    static final int DROP_TICKS = 70;

    private enum Phase { WAIT, CALL, DROP }

    private final int maxRounds;
    private final double startSeconds;
    private final ServerLevel level;
    private final BlockChanges changes;
    private final int x0, z0, top;
    private final ServerBossEvent bar = new ServerBossEvent(Component.empty(), BossEvent.BossBarColor.WHITE, BossEvent.BossBarOverlay.PROGRESS);
    private final Block[][][] tiles = new Block[LAYERS][SIZE / TILE][SIZE / TILE];
    private final boolean fallDamage;

    private Phase phase = Phase.WAIT;
    private int round = 0;
    private int ticks = REBUILD_TICKS;
    private int callTicks;
    private PartyCategories.Category called, previous;
    private boolean hinted;
    private Component hintLine;
    private boolean multiplayer;

    BlockPartySession(MinecraftServer server, ServerLevel level, Vec3 center, int maxRounds, double startSeconds) {
        super(server);
        this.level = level;
        this.changes = new BlockChanges(level);
        this.maxRounds = maxRounds;
        this.startSeconds = startSeconds;
        this.x0 = (int) Math.floor(center.x) - SIZE / 2;
        this.z0 = (int) Math.floor(center.z) - SIZE / 2;
        this.top = Math.min(level.getMaxY() - 10, Math.max((int) center.y + 60, 220));
        this.fallDamage = level.getGameRules().get(GameRules.FALL_DAMAGE);
    }

    private int layerY(int layer) { return top - layer * SPACING; }

    @Override
    public void start() {
        enrolOnlinePlayers();
        multiplayer = activePlayers().size() > 1;
        level.getGameRules().set(GameRules.FALL_DAMAGE, false, server);
        build();
        for (ServerPlayer p : activePlayers()) {
            remember(p);
            p.setGameMode(GameType.ADVENTURE);
            teleport(p, level, x0 + 2 + random.nextInt(SIZE - 4) + 0.5, top + 1, z0 + 2 + random.nextInt(SIZE - 4) + 0.5);
            bar.addPlayer(p);
        }
        broadcast(Msg.t("koinegames.blockparty.start",
            "Ἄρχεται ὁ χορὸς τῶν κύβων. Πέντε ἔδαφη· ὅταν κληθῇ γένος, στῆθι ἐπὶ κύβου τοῦ γένους τούτου· τὰ λοιπὰ ἀφανισθήσεται.")
            .withStyle(ChatFormatting.GOLD));
        bar.setName(Msg.t("koinegames.blockparty.ready", "Ἑτοιμάσθητε…"));
    }

    @Override
    public void stop() {
        cleanUp();
        super.stop();
    }

    @Override
    public boolean allowDeath(ServerPlayer p) {
        if (!participants.contains(p.getUUID()) || eliminated.contains(p.getUUID())) return true;
        fallOut(p);
        return false;
    }

    @Override
    public void tick() {
        if (finished()) return;
        for (ServerPlayer p : alivePlayers()) if (p.getY() < layerY(LAYERS - 1) - 3) fallOut(p);
        List<ServerPlayer> alive = alivePlayers();
        if (alive.isEmpty() || (multiplayer && alive.size() == 1) || (phase == Phase.WAIT && round >= maxRounds && ticks <= 1)) {
            for (ServerPlayer p : alive) addPoints(p, 5);
            cleanUp();
            finish();
            return;
        }
        ticks--;
        switch (phase) {
            case WAIT -> { if (ticks <= 0) call(); }
            case CALL -> {
                bar.setProgress(Math.max(0f, ticks / (float) callTicks));
                if (!hinted && ticks <= callTicks / 2) hint();
                countdown(ticks, alivePlayers(), callTitle(), hintLine);
                if (ticks <= 0) drop();
            }
            case DROP -> {
                if (ticks <= 0) {
                    for (ServerPlayer p : alivePlayers()) {
                        int floor = floorNumber(p);
                        addPoints(p, floor);
                        actionBar(p, Msg.t("koinegames.blockparty.floor", "Ἔδαφος %1$s · +%1$s", floor).withStyle(ChatFormatting.AQUA));
                    }
                    phase = Phase.WAIT;
                    ticks = REBUILD_TICKS;
                    if (round < maxRounds) build();
                }
            }
        }
    }

    /** Floor 5 is the top, 1 the bottom. */
    private int floorNumber(ServerPlayer p) {
        for (int l = 0; l < LAYERS; l++) if (p.getY() >= layerY(l) - 0.5) return LAYERS - l;
        return 0;
    }

    /**
     * Picks the next category, then lays every floor: 5-10 kinds of block per floor, at least
     * one and at most three of which fit the category, so every floor has somewhere to stand.
     */
    private void build() {
        List<PartyCategories.Category> cats = new ArrayList<>(PartyCategories.all());
        Collections.shuffle(cats, random);
        List<Block> pool = PartyCategories.floorBlocks();
        for (PartyCategories.Category c : cats) {
            if (c.equals(previous)) continue;
            long yes = pool.stream().filter(b -> PartyCategories.fits(b, c)).count();
            if (yes >= 2 && pool.size() - yes >= 6) { called = c; break; }
        }
        List<Block> yes = new ArrayList<>(), no = new ArrayList<>();
        for (Block b : pool) (PartyCategories.fits(b, called) ? yes : no).add(b);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int n = SIZE / TILE;
        clearBetween(pos);
        for (int l = 0; l < LAYERS; l++) {
            int kinds = 5 + random.nextInt(6);
            int fitting = Math.min(yes.size(), 1 + random.nextInt(3));
            Collections.shuffle(yes, random);
            Collections.shuffle(no, random);
            List<Block> mix = new ArrayList<>(yes.subList(0, fitting));
            mix.addAll(no.subList(0, Math.min(no.size(), kinds - fitting)));
            // Every kind appears at least once; the rest of the tiles are random.
            List<Block> deck = new ArrayList<>(mix);
            while (deck.size() < n * n) deck.add(mix.get(random.nextInt(mix.size())));
            Collections.shuffle(deck, random);
            for (int tx = 0; tx < n; tx++)
                for (int tz = 0; tz < n; tz++) {
                    Block b = deck.get(tx * n + tz);
                    tiles[l][tx][tz] = b;
                    BlockState s = b.defaultBlockState();
                    if (s.hasProperty(LeavesBlock.PERSISTENT)) s = s.setValue(LeavesBlock.PERSISTENT, true);
                    for (int dx = 0; dx < TILE; dx++)
                        for (int dz = 0; dz < TILE; dz++)
                            changes.set(pos.set(x0 + tx * TILE + dx, layerY(l), z0 + tz * TILE + dz), s);
                }
        }
    }

    /**
     * Empties the air between and around the floors (anything that flowed or grew there,
     * e.g. water), one block beyond the edges.
     */
    private void clearBetween(BlockPos.MutableBlockPos pos) {
        BlockState air = Blocks.AIR.defaultBlockState();
        for (int y = layerY(LAYERS - 1) - 3; y <= top + 4; y++) {
            if ((top - y) % SPACING == 0 && y >= layerY(LAYERS - 1) && y <= top) continue;
            for (int x = x0 - 1; x <= x0 + SIZE; x++)
                for (int z = z0 - 1; z <= z0 + SIZE; z++)
                    if (!level.getBlockState(pos.set(x, y, z)).isAir()) changes.set(pos, air);
        }
    }

    /** Category names are long: bold at the smaller title size. */
    private Component callTitle() {
        return Msg.titleSize(called.name().copy().withStyle(ChatFormatting.WHITE));
    }

    private void call() {
        round++;
        phase = Phase.CALL;
        hinted = false;
        hintLine = null;
        Sidebar.clearExtra();
        double secs = Math.max(2.0, startSeconds * Math.pow(0.92, round - 1));
        callTicks = ticks = (int) Math.round(secs * 20);
        Component name = called.name();
        bar.setName(Msg.t("koinegames.blockparty.bar", "%1$s (%2$s)", name, round));
        bar.setColor(BossEvent.BossBarColor.WHITE);
        bar.setProgress(1f);
        for (ServerPlayer p : activePlayers()) {
            title(p, callTitle(), Component.empty(), 0, callTicks + 10, 5);
            sound(p, SoundEvents.NOTE_BLOCK_PLING.value(), 1.0f + round * 0.03f);
        }
        KoineGames.LOG.info("Koine Games: blockparty round {}, {}", round, called.id());
    }

    /** Half way through, name a couple of fitting blocks on the floors. */
    private void hint() {
        hinted = true;
        Set<Block> fitting = new LinkedHashSet<>();
        for (Block[][] layer : tiles) for (Block[] row : layer) for (Block b : row) if (PartyCategories.fits(b, called)) fitting.add(b);
        List<Block> list = new ArrayList<>(fitting);
        Collections.shuffle(list, random);
        MutableComponent names = Component.empty();
        for (int i = 0; i < Math.min(2, list.size()); i++) {
            if (i > 0) names.append(Component.literal(" · "));
            names.append(BlockNames.component(list.get(i)));
        }
        names.withStyle(ChatFormatting.YELLOW);
        // The examples go on the scoreboard: small, close together, under "Παραδείγματα".
        hintLine = Msg.small(Msg.t("koinegames.blockparty.see_examples", "παραδείγματα ἐν δεξιᾷ").withStyle(ChatFormatting.YELLOW));
        List<Component> lines = new ArrayList<>();
        lines.add(Msg.t("koinegames.blockparty.examples", "Παραδείγματα·").withStyle(ChatFormatting.YELLOW));
        for (int i = 0; i < Math.min(2, list.size()); i++)
            lines.add(Component.literal(" ").append(BlockNames.component(list.get(i))).withStyle(ChatFormatting.WHITE));
        Sidebar.extra(lines);
        for (ServerPlayer p : activePlayers()) {
            title(p, callTitle(), hintLine, 0, ticks + 10, 5);
        }
    }

    private void drop() {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int n = SIZE / TILE;
        for (int l = 0; l < LAYERS; l++)
            for (int tx = 0; tx < n; tx++)
                for (int tz = 0; tz < n; tz++)
                    if (!PartyCategories.fits(tiles[l][tx][tz], called))
                        for (int dx = 0; dx < TILE; dx++)
                            for (int dz = 0; dz < TILE; dz++)
                                changes.set(pos.set(x0 + tx * TILE + dx, layerY(l), z0 + tz * TILE + dz), Blocks.AIR.defaultBlockState());
        bar.setColor(BossEvent.BossBarColor.RED);
        for (ServerPlayer p : activePlayers()) {
            sound(p, SoundEvents.NOTE_BLOCK_BASEDRUM.value(), 0.6f);
            title(p, Component.empty(), Msg.t("koinegames.blockparty.drop", "Πίπτουσιν!").withStyle(ChatFormatting.RED), 0, 25, 5);
        }
        previous = called;
        phase = Phase.DROP;
        ticks = DROP_TICKS;
    }

    private void fallOut(ServerPlayer p) {
        eliminate(p);
        teleport(p, level, x0 + SIZE / 2.0, top + 8, z0 + SIZE / 2.0);
    }

    private void cleanUp() {
        bar.removeAllPlayers();
        changes.restore();
        restorePlayers();
        // Put fall damage back a moment later, so nobody still mid-air is hurt by it.
        server.execute(() -> level.getGameRules().set(GameRules.FALL_DAMAGE, fallDamage, server));
    }
}
