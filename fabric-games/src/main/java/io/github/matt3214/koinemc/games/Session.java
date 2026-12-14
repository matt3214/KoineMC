package io.github.matt3214.koinemc.games;

import java.util.*;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;

/**
 * One running game: a mode's rules plus the shared parts every mode needs (players,
 * scores, titles, sounds, the final result). Only one session runs at a time.
 */
public abstract class Session {
    protected final MinecraftServer server;
    protected final Random random = new Random();
    protected final Map<UUID, Integer> scores = new LinkedHashMap<>();
    protected final Map<UUID, String> playerNames = new HashMap<>();
    protected final Set<UUID> participants = new LinkedHashSet<>();
    private boolean finished;

    protected Session(MinecraftServer server) {
        this.server = server;
    }

    /** Called once when the session starts. */
    public abstract void start();

    /** Called every server tick until {@link #finished()}. */
    public abstract void tick();

    /** /session skip: end the current round early. Modes without rounds may ignore it. */
    public void skip() {}

    /**
     * A chat line from a player while this session runs. Return false to keep it out of
     * public chat (e.g. a typed answer others shouldn't see).
     */
    public boolean onChat(ServerPlayer player, String text) { return true; }

    /**
     * A player is about to die while this session runs. Return false to cancel the death
     * (e.g. to turn it into an elimination).
     */
    public boolean allowDeath(ServerPlayer player) { return true; }

    /**
     * A player is about to break a block while this session runs. Return false to cancel
     * vanilla breaking (the session may break it itself).
     */
    public boolean beforeBreak(ServerPlayer player, ServerLevel level, BlockPos pos, BlockState state) { return true; }

    /** /session stop. Subclasses clean up (boss bars etc.) and call super. */
    public void stop() {
        finished = true;
        Sidebar.close();
        broadcast(Msg.t("koinegames.stopped", "Ἐπαύσατο ὁ ἀγών.").withStyle(ChatFormatting.GRAY));
    }

    public final boolean finished() { return finished; }

    // ---- players and scores ----

    /** Adds everyone online who isn't spectating; call at the start of each round so late joiners can play. */
    protected void enrolOnlinePlayers() {
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            if (p.isSpectator()) continue;
            participants.add(p.getUUID());
            scores.putIfAbsent(p.getUUID(), 0);
            playerNames.put(p.getUUID(), p.getGameProfile().name());
            Sidebar.set(playerNames.get(p.getUUID()), scores.get(p.getUUID()));
        }
    }

    /** Participants who are online and not spectating. */
    protected List<ServerPlayer> activePlayers() {
        List<ServerPlayer> out = new ArrayList<>();
        for (ServerPlayer p : server.getPlayerList().getPlayers())
            if (participants.contains(p.getUUID()) && !p.isSpectator()) out.add(p);
        return out;
    }

    protected void addPoints(ServerPlayer p, int points) {
        scores.merge(p.getUUID(), points, Integer::sum);
        playerNames.putIfAbsent(p.getUUID(), p.getGameProfile().name());
        Sidebar.set(playerNames.get(p.getUUID()), scores.get(p.getUUID()));
    }

    // ---- big text in the middle of the screen ----

    /** Greek numerals 1-3 for the countdown, with the keraia (U+0374). */
    private static final String[] COUNT = {"", "αʹ", "βʹ", "γʹ"};

    /**
     * The last three seconds of a timed call: the call stays as the big title and a red
     * γʹ βʹ αʹ ticks under it, with a click. Call every tick with the ticks left.
     */
    protected void countdown(int ticksLeft, Collection<ServerPlayer> players, Component call, Component extra) {
        if (ticksLeft % 20 != 0) return;
        int s = ticksLeft / 20;
        if (s < 1 || s > 3) return;
        MutableComponent sub = Component.empty();
        if (extra != null) sub.append(extra).append(Component.literal("   "));
        sub.append(Msg.bold(Component.literal(COUNT[s]).withStyle(ChatFormatting.RED)));
        for (ServerPlayer p : players) {
            title(p, call, sub, 0, 25, 0);
            sound(p, SoundEvents.NOTE_BLOCK_HAT.value(), 0.8f + 0.2f * (3 - s));
        }
    }

    /** "Εὖγε!" big and green, with what you found under it. */
    protected static void foundTitle(ServerPlayer p, Component what) {
        title(p, Msg.t("koinegames.well_done", "Εὖγε!").withStyle(ChatFormatting.GREEN),
            what.copy().withStyle(ChatFormatting.WHITE), 0, 30, 10);
    }

    /** Shown to everyone when a session begins: the game's name and a short line. */
    void intro(Component modeTitle) {
        Component sub = Msg.t("koinegames.begin", "Ἄρχεται ὁ ἀγών").withStyle(ChatFormatting.YELLOW);
        for (ServerPlayer p : server.getPlayerList().getPlayers()) if (!p.isSpectator()) {
            // Game names are long: the smaller title face so they fit across the screen.
            p.connection.send(new ClientboundSetTitlesAnimationPacket(5, 40, 10));
            p.connection.send(new ClientboundSetTitleTextPacket(noShadow(Msg.titleSize(modeTitle.copy().withStyle(ChatFormatting.GOLD)))));
            p.connection.send(new ClientboundSetSubtitleTextPacket(noShadow(sub)));
        }
    }

    private static String ordinal(int place) {
        String[] g = {"αʹ", "βʹ", "γʹ", "δʹ", "εʹ", "ϛʹ", "ζʹ", "ηʹ", "θʹ", "ιʹ"};
        return place <= g.length ? g[place - 1] : String.valueOf(place);
    }

    /** Final standings in chat, one line per player, best first. */
    private void standings() {
        List<Map.Entry<UUID, Integer>> sorted = new ArrayList<>(scores.entrySet());
        sorted.sort((a, b) -> b.getValue() - a.getValue());
        int place = 0, last = Integer.MIN_VALUE;
        for (int i = 0; i < sorted.size(); i++) {
            int s = sorted.get(i).getValue();
            if (s != last) { place = i + 1; last = s; }
            ChatFormatting colour = place == 1 ? ChatFormatting.GOLD : place == 2 ? ChatFormatting.WHITE : place == 3 ? ChatFormatting.RED : ChatFormatting.GRAY;
            broadcast(Component.literal(ordinal(place) + "  ").withStyle(colour)
                .append(Component.literal(playerNames.get(sorted.get(i).getKey())).withStyle(ChatFormatting.WHITE))
                .append(Component.literal("  " + s).withStyle(ChatFormatting.YELLOW)));
        }
    }

    protected Component scoreLine() {
        List<Map.Entry<UUID, Integer>> sorted = new ArrayList<>(scores.entrySet());
        sorted.sort((a, b) -> b.getValue() - a.getValue());
        MutableComponent line = Component.empty().withStyle(ChatFormatting.YELLOW);
        for (int i = 0; i < sorted.size(); i++) {
            if (i > 0) line.append(Component.literal("  ·  ").withStyle(ChatFormatting.DARK_GRAY));
            line.append(Component.literal(playerNames.get(sorted.get(i).getKey()) + " ").withStyle(ChatFormatting.WHITE));
            line.append(Msg.t("koinegames.points", "%s", sorted.get(i).getValue()));
        }
        return line;
    }

    /** Ends the session: scores, the winner as a title, a fanfare. */
    protected void finish() {
        finished = true;
        int best = scores.values().stream().max(Integer::compare).orElse(0);
        List<String> winners = new ArrayList<>();
        scores.forEach((id, s) -> { if (s == best && best > 0) winners.add(playerNames.get(id)); });
        broadcast(Msg.t("koinegames.end", "Τέλος τοῦ ἀγῶνος.").withStyle(ChatFormatting.GOLD));
        standings();
        Sidebar.clearExtra();
        Sidebar.heading(Msg.t("koinegames.final", "Τέλος τοῦ ἀγῶνος").withStyle(ChatFormatting.GOLD));
        Sidebar.closeAfter(20 * 20);
        MutableComponent result;
        boolean solo = participants.size() == 1;
        if (solo) result = Msg.t("koinegames.solo", "Ἔλαβες %s.", best);
        else if (winners.isEmpty()) result = Msg.t("koinegames.nobody", "Οὐδεὶς ἐνίκησεν.");
        else if (winners.size() == 1) result = Msg.t("koinegames.winner", "Ἐνίκησεν %s!", winners.get(0));
        else result = Msg.t("koinegames.winners", "Ἐνίκησαν %s!", String.join(", ", winners));
        result.withStyle(ChatFormatting.GOLD);
        broadcast(result);
        // Title: the winner's name big, the verb small, so long names still fit.
        Component big = solo || winners.isEmpty() ? result
            : Component.literal(String.join(", ", winners)).withStyle(ChatFormatting.GOLD);
        Component small = solo || winners.isEmpty() ? Component.empty()
            : Msg.t(winners.size() == 1 ? "koinegames.won" : "koinegames.won_plural", winners.size() == 1 ? "ἐνίκησεν" : "ἐνίκησαν")
                .withStyle(ChatFormatting.YELLOW);
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            title(p, big, small, 10, 60, 20);
            sound(p, SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 1.0f);
        }
    }

    // ---- arena modes: player state and eliminations ----

    private record SavedPlayer(GameType mode, ServerLevel level, Vec3 pos, float yRot, float xRot) {}

    private final Map<UUID, SavedPlayer> saved = new HashMap<>();
    protected final Set<UUID> eliminated = new HashSet<>();

    /** Remembers where a player was and their game mode, for {@link #restorePlayers()}. */
    protected void remember(ServerPlayer p) {
        saved.putIfAbsent(p.getUUID(), new SavedPlayer(p.gameMode(), p.level(), p.position(), p.getYRot(), p.getXRot()));
    }

    /** Puts every remembered player back where they were, in their old game mode. */
    protected void restorePlayers() {
        saved.forEach((id, s) -> {
            ServerPlayer p = server.getPlayerList().getPlayer(id);
            if (p == null) return;
            p.setGameMode(s.mode());
            p.teleportTo(s.level(), s.pos().x, s.pos().y, s.pos().z, Set.of(), s.yRot(), s.xRot(), false);
            p.resetFallDistance();
            p.setHealth(p.getMaxHealth());
            p.clearFire();
        });
        saved.clear();
    }

    protected void teleport(ServerPlayer p, ServerLevel level, double x, double y, double z) {
        p.teleportTo(level, x, y, z, Set.of(), p.getYRot(), p.getXRot(), false);
        p.resetFallDistance();
    }

    /** Takes a player out of the round: spectator mode, announced to everyone. */
    protected void eliminate(ServerPlayer p) {
        if (!eliminated.add(p.getUUID())) return;
        p.setGameMode(GameType.SPECTATOR);
        p.setHealth(p.getMaxHealth());
        p.clearFire();
        broadcast(Msg.t("koinegames.out", "%s ἐξέπεσεν.", p.getDisplayName()).withStyle(ChatFormatting.RED));
        title(p, Msg.t("koinegames.you_out", "Ἐξέπεσες").withStyle(ChatFormatting.RED),
            Msg.t("koinegames.watch", "θεώρει τοὺς λοιπούς").withStyle(ChatFormatting.GRAY), 0, 40, 10);
        sound(p, SoundEvents.ITEM_BREAK.value(), 0.8f);
    }

    /** Participants still in the game. */
    protected List<ServerPlayer> alivePlayers() {
        List<ServerPlayer> out = new ArrayList<>();
        for (ServerPlayer p : activePlayers()) if (!eliminated.contains(p.getUUID())) out.add(p);
        return out;
    }

    // ---- output helpers ----

    protected void broadcast(Component c) {
        server.getPlayerList().broadcastSystemMessage(c, false);
    }

    protected static void title(ServerPlayer p, Component title, Component subtitle, int fadeIn, int stay, int fadeOut) {
        p.connection.send(new ClientboundSetTitlesAnimationPacket(fadeIn, stay, fadeOut));
        p.connection.send(new ClientboundSetTitleTextPacket(noShadow(title.getStyle().getFont().equals(net.minecraft.network.chat.FontDescription.DEFAULT) ? Msg.bold(title) : title)));
        p.connection.send(new ClientboundSetSubtitleTextPacket(noShadow(subtitle)));
    }

    /** Titles without the drop shadow (Matthew's choice); children inherit it from the wrapper. */
    protected static Component noShadow(Component c) {
        return Component.empty().append(c).withStyle(s -> s.withoutShadow());
    }

    protected static void actionBar(ServerPlayer p, Component c) {
        p.displayClientMessage(c, true);
    }

    protected static void sound(ServerPlayer p, SoundEvent s, float pitch) {
        p.level().playSound(null, p.getX(), p.getY(), p.getZ(), s, SoundSource.PLAYERS, 0.8f, pitch);
    }
}
