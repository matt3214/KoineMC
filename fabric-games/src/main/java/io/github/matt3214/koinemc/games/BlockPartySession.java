package io.github.matt3214.koinemc.games;

import java.util.*;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.BossEvent;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/**
 * Block Party. A floor of coloured wool hangs in the sky. A colour is called by its Koine
 * name only; when time runs out every other colour vanishes and anyone not on the right
 * colour falls out. Each round is faster. Last one standing wins.
 */
public final class BlockPartySession extends Session {
    static final int SIZE = 30;
    static final int TILE = 3;
    static final int DROP_TICKS = 50;
    static final int REBUILD_TICKS = 30;
    static final Block[] WOOL = {
        Blocks.WHITE_WOOL, Blocks.ORANGE_WOOL, Blocks.MAGENTA_WOOL, Blocks.LIGHT_BLUE_WOOL,
        Blocks.YELLOW_WOOL, Blocks.LIME_WOOL, Blocks.PINK_WOOL, Blocks.GRAY_WOOL,
        Blocks.LIGHT_GRAY_WOOL, Blocks.CYAN_WOOL, Blocks.PURPLE_WOOL, Blocks.BLUE_WOOL,
        Blocks.BROWN_WOOL, Blocks.GREEN_WOOL, Blocks.RED_WOOL, Blocks.BLACK_WOOL
    };
    /** Easy, clearly different colours first; the rest join as rounds go on. */
    static final int[] ORDER = {14, 11, 4, 13, 0, 15, 1, 10, 6, 3, 5, 12, 7, 9, 2, 8};

    private enum Phase { WAIT, CALL, DROP }

    private final int maxRounds;
    private final double startSeconds;
    private final ServerLevel level;
    private final BlockChanges changes;
    private final int x0, z0, y;
    private final ServerBossEvent bar = new ServerBossEvent(Component.empty(), BossEvent.BossBarColor.WHITE, BossEvent.BossBarOverlay.PROGRESS);
    private final int[][] tiles = new int[SIZE / TILE][SIZE / TILE];

    private Phase phase = Phase.WAIT;
    private int round = 0;
    private int ticks = 60;
    private int callTicks;
    private int called;
    private boolean hinted;
    private boolean multiplayer;

    BlockPartySession(MinecraftServer server, ServerLevel level, Vec3 center, int maxRounds, double startSeconds) {
        super(server);
        this.level = level;
        this.changes = new BlockChanges(level);
        this.maxRounds = maxRounds;
        this.startSeconds = startSeconds;
        this.x0 = (int) Math.floor(center.x) - SIZE / 2;
        this.z0 = (int) Math.floor(center.z) - SIZE / 2;
        this.y = Math.min(level.getMaxY() - 20, Math.max((int) center.y + 40, 200));
    }

    @Override
    public void start() {
        enrolOnlinePlayers();
        multiplayer = activePlayers().size() > 1;
        paint(Math.min(WOOL.length, 6));
        for (ServerPlayer p : activePlayers()) {
            remember(p);
            p.setGameMode(GameType.ADVENTURE);
            teleport(p, level, x0 + 2 + random.nextInt(SIZE - 4) + 0.5, y + 1, z0 + 2 + random.nextInt(SIZE - 4) + 0.5);
            bar.addPlayer(p);
        }
        broadcast(Msg.t("koinegames.blockparty.start",
            "Ἄρχεται ὁ χορὸς τῶν χρωμάτων. Ὅταν κληθῇ χρῶμα, στῆθι ἐπ᾿ αὐτοῦ· τὰ λοιπὰ ἀφανισθήσεται.")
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
        for (ServerPlayer p : alivePlayers()) if (p.getY() < y - 3) fallOut(p);
        List<ServerPlayer> alive = alivePlayers();
        if (alive.isEmpty() || (multiplayer && alive.size() == 1) || (phase == Phase.WAIT && round >= maxRounds && ticks <= 0)) {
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
                if (ticks <= 0) drop();
            }
            case DROP -> {
                if (ticks <= 0) {
                    for (ServerPlayer p : alivePlayers()) addPoints(p, 1);
                    phase = Phase.WAIT;
                    ticks = REBUILD_TICKS;
                    if (round < maxRounds) paint(Math.min(WOOL.length, 6 + round));
                }
            }
        }
    }

    private void call() {
        round++;
        hinted = false;
        double secs = Math.max(1.5, startSeconds * Math.pow(0.9, round - 1));
        callTicks = ticks = (int) Math.round(secs * 20);
        // Call a colour that is on the floor.
        called = tiles[random.nextInt(tiles.length)][random.nextInt(tiles.length)];
        Component name = BlockNames.component(WOOL[called]);
        bar.setName(Msg.t("koinegames.blockparty.bar", "%1$s (%2$s)", name, round));
        bar.setColor(BossEvent.BossBarColor.WHITE);
        bar.setProgress(1f);
        for (ServerPlayer p : activePlayers()) {
            title(p, name.copy().withStyle(ChatFormatting.WHITE, ChatFormatting.BOLD), Component.empty(), 0, callTicks + 10, 5);
            sound(p, SoundEvents.NOTE_BLOCK_PLING.value(), 1.0f + round * 0.03f);
        }
        phase = Phase.CALL;
    }

    /** Half way through, show the colour itself for anyone still searching. */
    private void hint() {
        hinted = true;
        int rgb = DyeColor.values()[called].getTextColor();
        Component name = BlockNames.component(WOOL[called]);
        Component swatch = Component.literal("■ ■ ■").withColor(rgb);
        for (ServerPlayer p : activePlayers())
            title(p, name.copy().withStyle(ChatFormatting.WHITE, ChatFormatting.BOLD), swatch, 0, ticks + 10, 5);
    }

    private void drop() {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int tx = 0; tx < tiles.length; tx++)
            for (int tz = 0; tz < tiles.length; tz++)
                if (tiles[tx][tz] != called)
                    for (int dx = 0; dx < TILE; dx++)
                        for (int dz = 0; dz < TILE; dz++)
                            changes.set(pos.set(x0 + tx * TILE + dx, y, z0 + tz * TILE + dz), Blocks.AIR.defaultBlockState());
        bar.setColor(BossEvent.BossBarColor.RED);
        for (ServerPlayer p : activePlayers()) sound(p, SoundEvents.NOTE_BLOCK_BASEDRUM.value(), 0.6f);
        phase = Phase.DROP;
        ticks = DROP_TICKS;
    }

    /** Lays a fresh random pattern using the first {@code colours} colours of {@link #ORDER}. */
    private void paint(int colours) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int tx = 0; tx < tiles.length; tx++)
            for (int tz = 0; tz < tiles.length; tz++) {
                int c = ORDER[random.nextInt(colours)];
                tiles[tx][tz] = c;
                for (int dx = 0; dx < TILE; dx++)
                    for (int dz = 0; dz < TILE; dz++)
                        changes.set(pos.set(x0 + tx * TILE + dx, y, z0 + tz * TILE + dz), WOOL[c].defaultBlockState());
            }
    }

    private void fallOut(ServerPlayer p) {
        eliminate(p);
        teleport(p, level, x0 + SIZE / 2.0, y + 8, z0 + SIZE / 2.0);
    }

    private void cleanUp() {
        bar.removeAllPlayers();
        changes.restore();
        restorePlayers();
    }
}
