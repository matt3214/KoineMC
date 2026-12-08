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
import net.minecraft.tags.FluidTags;
import net.minecraft.world.BossEvent;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

/**
 * Lava Rises. A walled square of the world around the starter fills with lava one layer
 * at a time. Gather and build up during the head start; last one alive wins. Now and then
 * every 30 seconds a Greek letter is called: type the Koine name of any block starting
 * with it and you get one of that block (each block once per player per letter). Every changed block (lava,
 * barrier wall) is put back when the session ends.
 */
public final class LavaRiseSession extends Session {
    static final int WALL_AHEAD = 12;
    static final int LETTER_EVERY = 30 * 20;

    private enum Phase { PREP, RISE }

    private final ServerLevel level;
    private final BlockChanges changes;
    private final int size, layerTicks, prepTicks;
    private final int x0, z0;
    private final ServerBossEvent bar = new ServerBossEvent(Component.empty(), BossEvent.BossBarColor.RED, BossEvent.BossBarOverlay.PROGRESS);
    private final Map<UUID, Set<Block>> claimed = new HashMap<>();
    private final int fireSpread;

    private Phase phase = Phase.PREP;
    private int ticks;
    private int lavaY;
    private int wallTop;
    private int layers = 0;
    private boolean multiplayer;
    private char letter = 0;
    private int letterIn = 100;

    LavaRiseSession(MinecraftServer server, ServerLevel level, Vec3 center, int size, int layerSeconds, int prepSeconds) {
        super(server);
        this.level = level;
        this.changes = new BlockChanges(level);
        this.size = size;
        this.layerTicks = layerSeconds * 20;
        this.prepTicks = prepSeconds * 20;
        this.x0 = (int) Math.floor(center.x) - size / 2;
        this.z0 = (int) Math.floor(center.z) - size / 2;
        this.fireSpread = level.getGameRules().get(GameRules.FIRE_SPREAD_RADIUS_AROUND_PLAYER);
    }

    @Override
    public void start() {
        enrolOnlinePlayers();
        multiplayer = activePlayers().size() > 1;
        // Lava starts at the lowest ground in the arena; fire can't spread while it runs.
        int low = Integer.MAX_VALUE;
        for (int x = 0; x < size; x++)
            for (int z = 0; z < size; z++)
                low = Math.min(low, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x0 + x, z0 + z));
        lavaY = Math.max(level.getMinY() + 1, low - 1);
        wallTop = lavaY - 1;
        raiseWall(lavaY + WALL_AHEAD);
        level.getGameRules().set(GameRules.FIRE_SPREAD_RADIUS_AROUND_PLAYER, 0, server);

        int cx = x0 + size / 2, cz = z0 + size / 2;
        int top = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, cx, cz);
        for (ServerPlayer p : activePlayers()) {
            remember(p);
            p.setGameMode(GameType.SURVIVAL);
            teleport(p, level, cx + 0.5 + random.nextInt(5) - 2, top + 1, cz + 0.5 + random.nextInt(5) - 2);
            bar.addPlayer(p);
        }
        ticks = prepTicks;
        broadcast(Msg.t("koinegames.lavarise.start",
            "Ἄρχεται ὁ ἀγὼν τοῦ ῥύακος. Συνάγετε λίθους καὶ ἀνάβητε· ὁ ῥύαξ ἀναβήσεται καθ᾿ ἕνα ὄροφον.")
            .withStyle(ChatFormatting.GOLD));
    }

    @Override
    public void stop() {
        cleanUp();
        super.stop();
    }

    @Override
    public boolean allowDeath(ServerPlayer p) {
        if (!participants.contains(p.getUUID()) || eliminated.contains(p.getUUID())) return true;
        eliminate(p);
        teleport(p, level, x0 + size / 2.0, Math.max(p.getY(), lavaY) + 10, z0 + size / 2.0);
        return false;
    }

    @Override
    public boolean onChat(ServerPlayer p, String text) {
        if (letter == 0 || eliminated.contains(p.getUUID()) || !participants.contains(p.getUUID())) return true;
        Block block = BlockNames.fromAnswer(text);
        if (block == null) return true; // ordinary chat
        if (BlockNames.letter(block) != letter) {
            actionBar(p, Msg.t("koinegames.lavarise.wrong_letter", "%1$s οὐκ ἄρχεται ἀπὸ τοῦ %2$s",
                BlockNames.component(block), String.valueOf(GreekLetters.upper(letter))).withStyle(ChatFormatting.RED));
            return false;
        }
        if (!claimed.computeIfAbsent(p.getUUID(), k -> new HashSet<>()).add(block)) {
            actionBar(p, Msg.t("koinegames.lavarise.already", "Ἤδη ἔλαβες %s", BlockNames.component(block)).withStyle(ChatFormatting.GRAY));
            return false;
        }
        p.getInventory().add(new ItemStack(block.asItem(), 1));
        actionBar(p, Msg.t("koinegames.lavarise.reward", "Εὖγε! +αʹ %s", BlockNames.component(block)).withStyle(ChatFormatting.GREEN));
        foundTitle(p, Component.literal("+αʹ ").append(BlockNames.component(block)));
        sound(p, SoundEvents.EXPERIENCE_ORB_PICKUP, 1.2f);
        return false;
    }

    @Override
    public void tick() {
        if (finished()) return;
        List<ServerPlayer> alive = alivePlayers();
        if (alive.isEmpty() || (multiplayer && alive.size() == 1) || lavaY >= level.getMaxY() - 2) {
            for (ServerPlayer p : alive) addPoints(p, 5);
            cleanUp();
            finish();
            return;
        }
        if (--letterIn <= 0) callLetter();
        ticks--;
        if (phase == Phase.PREP) {
            int secs = (ticks + 19) / 20;
            bar.setName(withLetter(Msg.t("koinegames.lavarise.prep", "Ἑτοιμάσθητε· ὁ ῥύαξ ἀναβαίνει μετὰ %s", secs)));
            bar.setProgress(Math.max(0f, ticks / (float) prepTicks));
            countdown(ticks, alivePlayers(), Msg.t("koinegames.lavarise.coming", "Ὁ ῥύαξ ἔρχεται").withStyle(ChatFormatting.GOLD), null);
            if (ticks <= 0) {
                phase = Phase.RISE;
                ticks = 0;
                for (ServerPlayer p : alivePlayers())
                    title(p, Msg.t("koinegames.lavarise.rising", "Ὁ ῥύαξ ἀναβαίνει!").withStyle(ChatFormatting.RED), Component.empty(), 0, 40, 10);
            }
            return;
        }
        bar.setProgress(Math.max(0f, ticks / (float) layerTicks));
        if (ticks > 0) return;
        rise();
        ticks = layerTicks;
        bar.setName(withLetter(Msg.t("koinegames.lavarise.bar", "Ὁ ῥύαξ· ὄροφος %1$s (Y %2$s)", layers, lavaY)));
    }

    /** Fills the next layer: every empty or replaceable spot becomes a lava source. */
    private void rise() {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        BlockState lava = Blocks.LAVA.defaultBlockState();
        for (int x = 0; x < size; x++)
            for (int z = 0; z < size; z++) {
                pos.set(x0 + x, lavaY, z0 + z);
                BlockState s = level.getBlockState(pos);
                if (s.is(Blocks.LAVA) && s.getFluidState().isSource()) continue;
                if (s.isAir() || s.canBeReplaced() || s.getFluidState().is(FluidTags.WATER) || s.getFluidState().is(FluidTags.LAVA))
                    changes.set(pos, lava);
            }
        lavaY++;
        layers++;
        raiseWall(lavaY + WALL_AHEAD);
        for (ServerPlayer p : alivePlayers()) {
            addPoints(p, 1);
            sound(p, SoundEvents.LAVA_POP, 0.8f);
        }
    }

    /** A barrier ring just outside the arena keeps lava and players in. */
    private void raiseWall(int upTo) {
        upTo = Math.min(upTo, level.getMaxY());
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        BlockState barrier = Blocks.BARRIER.defaultBlockState();
        for (int yy = wallTop + 1; yy <= upTo; yy++)
            for (int i = -1; i <= size; i++) {
                for (int[] c : new int[][] {{i, -1}, {i, size}, {-1, i}, {size, i}}) {
                    pos.set(x0 + c[0], yy, z0 + c[1]);
                    if (!changes.touched(pos)) changes.set(pos, barrier);
                }
            }
        wallTop = Math.max(wallTop, upTo);
    }

    private Component withLetter(Component c) {
        if (letter == 0) return c;
        return c.copy().append(Component.literal("  ·  " + GreekLetters.upper(letter)).withStyle(ChatFormatting.GOLD));
    }

    private void callLetter() {
        letterIn = LETTER_EVERY;
        List<Character> pool = new ArrayList<>(BlockNames.letters(4));
        if (pool.size() > 1) pool.remove((Character) letter);
        letter = pool.get(random.nextInt(pool.size()));
        claimed.clear();
        String upper = String.valueOf(GreekLetters.upper(letter));
        broadcast(Msg.t("koinegames.lavarise.letter",
                "Γράμμα %1$s (%2$s)· γράψον ὄνομα κύβου ἀπὸ τοῦ %1$s ἀρχομένου καὶ λήμψῃ ἕνα.",
                Component.literal(upper).withStyle(ChatFormatting.GOLD), GreekLetters.name(letter))
            .withStyle(ChatFormatting.YELLOW));
        for (ServerPlayer p : activePlayers()) {
            title(p, Component.literal(upper + " " + letter).withStyle(ChatFormatting.GOLD),
                Msg.t("koinegames.lavarise.letter_sub", "γράψον ὄνομα κύβου").withStyle(ChatFormatting.YELLOW), 5, 40, 10);
            sound(p, SoundEvents.NOTE_BLOCK_BELL.value(), 1.0f);
        }
    }

    private void cleanUp() {
        bar.removeAllPlayers();
        changes.restore();
        level.getGameRules().set(GameRules.FIRE_SPREAD_RADIUS_AROUND_PLAYER, fireSpread, server);
        restorePlayers();
    }
}
