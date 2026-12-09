package io.github.matt3214.koinemc.games;

import java.util.*;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.BossEvent;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Random drops (after Dream's "Item Drops Are Random And Multiplied"). For this session
 * every kind of block drops its own random item (with the optional doubling, twice as
 * many each time anyone breaks that kind). Drops are announced by their Koine names only. Points for each new
 * block-to-item link you find, and +5 for the first to hold each "wanted" item.
 */
public final class RandomDropsSession extends Session {
    static final int MAX_DROP = 256;
    static final int WANTED_EVERY = 120 * 20;
    /** Blocks everyone can reach fast; wanted items are what these drop. */
    static final Block[] COMMON = {
        Blocks.STONE, Blocks.DIRT, Blocks.GRASS_BLOCK, Blocks.SAND, Blocks.GRAVEL, Blocks.OAK_LOG,
        Blocks.BIRCH_LOG, Blocks.SPRUCE_LOG, Blocks.OAK_LEAVES, Blocks.COBBLESTONE, Blocks.DEEPSLATE,
        Blocks.SHORT_GRASS, Blocks.ANDESITE, Blocks.GRANITE, Blocks.DIORITE, Blocks.COAL_ORE, Blocks.SNOW
    };
    static final Set<String> NOT_DROPPED = Set.of(
        "air", "barrier", "light", "structure_void", "structure_block", "jigsaw", "command_block",
        "chain_command_block", "repeating_command_block", "command_block_minecart", "debug_stick",
        "knowledge_book", "test_block", "test_instance_block", "bedrock", "end_portal_frame", "reinforced_deepslate");

    private final int totalTicks;
    private final boolean multiply;
    private final List<Item> pool = new ArrayList<>();
    private final Map<Block, Item> links = new HashMap<>();
    private final Map<Block, Integer> breaks = new HashMap<>();
    private final Set<Block> discovered = new HashSet<>();
    private final ServerBossEvent bar = new ServerBossEvent(Component.empty(), BossEvent.BossBarColor.GREEN, BossEvent.BossBarOverlay.PROGRESS);

    private final Map<java.util.UUID, GameType> oldModes = new HashMap<>();
    private int ticksLeft;
    private int wantedIn = 200;
    private Item wanted;

    RandomDropsSession(MinecraftServer server, int minutes, boolean multiply) {
        super(server);
        this.totalTicks = this.ticksLeft = minutes * 60 * 20;
        this.multiply = multiply;
        for (Item item : BuiltInRegistries.ITEM) {
            String path = BuiltInRegistries.ITEM.getKey(item).getPath();
            if (item != Items.AIR && !NOT_DROPPED.contains(path)) pool.add(item);
        }
    }

    @Override
    public void start() {
        enrolOnlinePlayers();
        for (ServerPlayer p : activePlayers()) {
            bar.addPlayer(p);
            if (p.gameMode() != GameType.SURVIVAL) { oldModes.put(p.getUUID(), p.gameMode()); p.setGameMode(GameType.SURVIVAL); }
        }
        broadcast(Msg.t("koinegames.randomdrops.start",
            "Ἄρχεται ὁ ἀγὼν τῶν τυχαίων. Ἕκαστος κύβος δίδωσιν ἄλλο τι. Εὑρὲ ὅσα δύνασαι.")
            .withStyle(ChatFormatting.GOLD));
        if (multiply)
            broadcast(Msg.t("koinegames.randomdrops.doubling", "Διπλασιάζεται· ἕκαστος κύβος δίδωσιν διπλάσιον ἑκάστοτε.").withStyle(ChatFormatting.YELLOW));
    }

    @Override
    public void stop() {
        cleanUp();
        super.stop();
    }

    @Override
    public boolean beforeBreak(ServerPlayer p, ServerLevel level, BlockPos pos, BlockState state) {
        if (!participants.contains(p.getUUID()) || p.gameMode() != GameType.SURVIVAL || state.isAir()) return true;
        Block block = state.getBlock();
        Item item = link(block);
        int n = breaks.merge(block, 1, Integer::sum);
        int count = multiply ? (int) Math.min(MAX_DROP, 1L << Math.min(20, n - 1)) : 1;
        level.destroyBlock(pos, false, p);
        dropStacks(level, pos, item, count);

        Component itemName = Component.translatableWithFallback(item.getDescriptionId(), koine(item.getDescriptionId(), item));
        actionBar(p, Component.empty().append(itemName.copy().withStyle(ChatFormatting.AQUA))
            .append(Component.literal(" ×" + count).withStyle(ChatFormatting.WHITE)));
        if (discovered.add(block)) {
            addPoints(p, 1);
            broadcast(Msg.t("koinegames.randomdrops.found", "%1$s εὗρεν· %2$s → %3$s",
                    p.getDisplayName(), BlockNames.component(block), itemName.copy().withStyle(ChatFormatting.AQUA))
                .withStyle(ChatFormatting.GRAY));
        }
        return false;
    }

    @Override
    public void tick() {
        if (finished()) return;
        ticksLeft--;
        bar.setProgress(Math.max(0f, ticksLeft / (float) totalTicks));
        if (ticksLeft % 20 == 0) {
            int secs = ticksLeft / 20;
            Component time = Component.literal(String.format(Locale.ROOT, "%d:%02d", secs / 60, secs % 60));
            bar.setName(wanted == null
                ? Msg.t("koinegames.randomdrops.bar", "Τύχη · %s", time)
                : Msg.t("koinegames.randomdrops.bar_wanted", "Ζητεῖται· %1$s · %2$s", wantedName(), time));
            checkWanted();
        }
        if (--wantedIn <= 0) callWanted();
        if (ticksLeft <= 0) { cleanUp(); finish(); }
    }

    private Item link(Block block) {
        return links.computeIfAbsent(block, b -> pool.get(random.nextInt(pool.size())));
    }

    private void callWanted() {
        wantedIn = WANTED_EVERY;
        wanted = link(COMMON[random.nextInt(COMMON.length)]);
        Component name = wantedName().copy().withStyle(ChatFormatting.GOLD);
        broadcast(Msg.t("koinegames.randomdrops.wanted", "Ζητεῖται· %s. Ὁ πρῶτος ἔχων λαμβάνει εʹ.", name).withStyle(ChatFormatting.YELLOW));
        for (ServerPlayer p : activePlayers()) {
            sound(p, SoundEvents.NOTE_BLOCK_BELL.value(), 1.2f);
            title(p, Msg.t("koinegames.randomdrops.wanted_title", "Ζητεῖται").withStyle(ChatFormatting.YELLOW), name, 5, 50, 10);
        }
    }

    private void checkWanted() {
        if (wanted == null) return;
        for (ServerPlayer p : activePlayers()) {
            if (p.getInventory().contains(new ItemStack(wanted))) {
                addPoints(p, 5);
                broadcast(Msg.t("koinegames.randomdrops.got_wanted", "%1$s ἔχει %2$s (+5)", p.getDisplayName(), wantedName())
                    .withStyle(ChatFormatting.GREEN));
                sound(p, SoundEvents.PLAYER_LEVELUP, 1.2f);
                foundTitle(p, Component.empty().append(wantedName()).append(Component.literal("  +5").withStyle(ChatFormatting.YELLOW)));
                wanted = null;
                return;
            }
        }
    }

    private Component wantedName() {
        return Component.translatableWithFallback(wanted.getDescriptionId(), koine(wanted.getDescriptionId(), wanted));
    }

    private static String koine(String key, Item item) {
        String g = BlockNames.name(key);
        return g != null ? g : item.getName().getString();
    }

    private static void dropStacks(ServerLevel level, BlockPos pos, Item item, int count) {
        int max = Math.max(1, item.getDefaultMaxStackSize());
        while (count > 0) {
            int n = Math.min(count, max);
            count -= n;
            ItemEntity e = new ItemEntity(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, new ItemStack(item, n));
            e.setDefaultPickUpDelay();
            level.addFreshEntity(e);
        }
    }

    private void cleanUp() {
        bar.removeAllPlayers();
        // Players keep what they found and stay where they are; only the game mode goes back.
        oldModes.forEach((id, mode) -> {
            ServerPlayer p = server.getPlayerList().getPlayer(id);
            if (p != null) p.setGameMode(mode);
        });
        oldModes.clear();
    }
}
