package io.github.matt3214.koinemc.games;

import java.util.*;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.BossEvent;
import net.minecraft.world.phys.Vec3;

/**
 * "Say its name". Each round an item floats in front of every player; they type its Koine
 * name in chat (hidden from the others until the reveal). A panel of models scores how
 * close each answer is (0-4); points are the rounded panel score, plus 1 for the closest.
 */
public final class SayNameSession extends Session {
    static final int PAUSE_TICKS = 100;
    static final String TAG = "koinegames";

    private enum Phase { PAUSE, ASK, JUDGING }

    private final int rounds;
    private final int roundTicks;
    private final ServerBossEvent bar = new ServerBossEvent(Component.empty(), BossEvent.BossBarColor.BLUE, BossEvent.BossBarOverlay.PROGRESS);
    private final Map<UUID, String> answers = new LinkedHashMap<>();
    private final Set<UUID> solved = new HashSet<>();
    private final Set<Lexicon.Word> used = new HashSet<>();

    private Phase phase = Phase.PAUSE;
    private Lexicon.Word word;
    private int round = 0;
    private int ticksLeft = 0;
    private int pauseLeft = 40;
    private boolean hinted;
    /** The answer as shown letter by letter (article dropped), and which letters are showing. */
    private String shown = "";
    private boolean[] revealed = new boolean[0];
    private List<Integer> revealOrder = new ArrayList<>();

    SayNameSession(MinecraftServer server, int rounds, int seconds) {
        super(server);
        this.rounds = rounds;
        this.roundTicks = seconds * 20;
    }

    @Override
    public void start() {
        broadcast(Msg.t("koinegames.sayname.start",
            "Ἄρχεται ὁ ἀγὼν τῶν ὀνομάτων. Ὅταν φανῇ τι, μάντευε τὸ ὄνομα ἐν τῇ ὁμιλίᾳ ὁσάκις θέλεις· τὰ ὀρθὰ καὶ τὰ ἐγγὺς κρύπτεται.")
            .withStyle(ChatFormatting.GOLD));
        if (GamesConfig.get().key().isEmpty())
            broadcast(Msg.t("koinegames.sayname.nokey",
                "Οὐκ ἔστιν κλεὶς OpenRouter ἐν config/koinegames.json· κρίνει μόνον ἡ ὀρθογραφία.").withStyle(ChatFormatting.GRAY));
    }

    @Override
    public void stop() {
        cleanUp();
        super.stop();
    }

    @Override
    public void skip() {
        if (phase == Phase.ASK) ticksLeft = 1;
    }

    /**
     * Guessing works like skribbl.io: guesses appear in public chat so everyone sees them,
     * except an exact answer (hidden, announced as "X found it") or a very close one
     * (hidden, "close!" told only to the guesser), so the name isn't given away. Guess as
     * often as you like until you get it; your last guess is what the judges score.
     */
    @Override
    public boolean onChat(ServerPlayer p, String text) {
        if (phase != Phase.ASK || !participants.contains(p.getUUID())) return true;
        String guess = text.strip();
        if (guess.isEmpty()) return false;
        UUID id = p.getUUID();
        if (solved.contains(id)) {
            actionBar(p, Msg.t("koinegames.sayname.solved_quiet", "Ἤδη εὗρες· σιώπα!").withStyle(ChatFormatting.GRAY));
            return false; // already solved: keep quiet so others aren't helped
        }
        answers.put(id, guess);
        if (Answers.exact(guess, word.references())) {
            solved.add(id);
            sound(p, SoundEvents.PLAYER_LEVELUP, 1.4f);
            actionBar(p, Msg.t("koinegames.sayname.you_found", "Εὖγε! «%s»", guess).withStyle(ChatFormatting.GREEN));
            foundTitle(p, Component.literal("«" + guess + "»"));
            broadcast(Msg.t("koinegames.sayname.found_by", "%s εὗρεν τὸ ὄνομα!", p.getDisplayName()).withStyle(ChatFormatting.GREEN));
            return false;
        }
        if (Answers.localScore(guess, word.references()) >= 3) {
            actionBar(p, Msg.t("koinegames.sayname.close", "«%s» ἐγγύς ἐστιν!", guess).withStyle(ChatFormatting.YELLOW));
            p.sendSystemMessage(Msg.t("koinegames.sayname.close", "«%s» ἐγγύς ἐστιν!", guess).withStyle(ChatFormatting.YELLOW));
            return false;
        }
        return true; // a wrong guess: everyone sees it
    }

    @Override
    public void tick() {
        if (finished()) return;
        switch (phase) {
            case PAUSE -> {
                if (--pauseLeft > 0) return;
                if (round >= rounds) { cleanUp(); finish(); return; }
                beginRound();
            }
            case ASK -> {
                ticksLeft--;
                bar.setProgress(Math.max(0f, ticksLeft / (float) roundTicks));
                List<ServerPlayer> active = activePlayers();
                if (ticksLeft % 20 == 0) showLetters(active);
                if (ticksLeft == 5 * 20) bar.setColor(BossEvent.BossBarColor.RED);
                List<ServerPlayer> guessing = new ArrayList<>();
                for (ServerPlayer p : active) if (!solved.contains(p.getUUID())) guessing.add(p);
                countdown(ticksLeft, guessing, Msg.t("koinegames.sayname.what", "Τί ἐστιν τοῦτο;").withStyle(ChatFormatting.GOLD), null);
                boolean everyone = !active.isEmpty() && active.stream().allMatch(p -> solved.contains(p.getUUID()));
                if (ticksLeft <= 0 || everyone) startJudging();
            }
            case JUDGING -> { /* waiting for the panel; reveal() moves on */ }
        }
    }

    private void beginRound() {
        round++;
        answers.clear();
        solved.clear();
        hinted = false;
        enrolOnlinePlayers();
        word = pickWord();
        if (word == null) { cleanUp(); finish(); return; }
        prepareLetters();
        KoineGames.LOG.info("Koine Games: sayname round {}/{}, {} = {}", round, rounds, word.english(), word.lemma());
        phase = Phase.ASK;
        ticksLeft = roundTicks;
        bar.setName(Msg.t("koinegames.sayname.bar", "Τί ἐστιν τοῦτο; (%1$s/%2$s)", round, rounds));
        bar.setColor(BossEvent.BossBarColor.BLUE);
        bar.setProgress(1f);
        killDisplays();
        String itemId = BuiltInRegistries.ITEM.getKey(word.item()).toString();
        Component title = Msg.t("koinegames.sayname.what", "Τί ἐστιν τοῦτο;").withStyle(ChatFormatting.GOLD);
        Component subtitle = Msg.t("koinegames.sayname.write", "Γράψον τὸ ὄνομα").withStyle(ChatFormatting.YELLOW);
        for (ServerPlayer p : activePlayers()) {
            bar.addPlayer(p);
            showItem(p, itemId);
            title(p, title, subtitle, 5, 30, 10);
            sound(p, SoundEvents.NOTE_BLOCK_CHIME.value(), 1.0f);
        }
    }

    private Lexicon.Word pickWord() {
        List<Lexicon.Word> pool = new ArrayList<>(Lexicon.items());
        pool.removeAll(used);
        if (pool.isEmpty()) { used.clear(); pool = new ArrayList<>(Lexicon.items()); }
        if (pool.isEmpty()) return null;
        Lexicon.Word w = pool.get(random.nextInt(pool.size()));
        used.add(w);
        return w;
    }

    /**
     * skribbl.io style: the answer's letters show as blanks from the start, and letters are
     * uncovered one by one from a quarter of the way in, up to half of them by the end.
     */
    private void prepareLetters() {
        String lemma = java.text.Normalizer.normalize(word.lemma(), java.text.Normalizer.Form.NFC).trim();
        String[] parts = lemma.split(" +");
        if (parts.length > 1 && Set.of("ο", "η", "το", "οι", "αι", "τα").contains(Answers.normalize(parts[0])))
            lemma = lemma.substring(parts[0].length()).trim();
        shown = lemma;
        revealed = new boolean[shown.length()];
        revealOrder = new ArrayList<>();
        for (int i = 0; i < shown.length(); i++) if (Character.isLetter(shown.charAt(i))) revealOrder.add(i);
        Collections.shuffle(revealOrder, random);
        if (!revealOrder.isEmpty()) { // the first letter comes first
            revealOrder.remove((Integer) firstLetterIndex());
            revealOrder.add(0, firstLetterIndex());
        }
    }

    private int firstLetterIndex() {
        for (int i = 0; i < shown.length(); i++) if (Character.isLetter(shown.charAt(i))) return i;
        return 0;
    }

    private void showLetters(List<ServerPlayer> active) {
        double elapsed = 1.0 - ticksLeft / (double) roundTicks;
        int max = (revealOrder.size() + 1) / 2;
        int want = elapsed < 0.25 ? 0 : (int) Math.min(max, Math.floor((elapsed - 0.25) / 0.6 * max) + 1);
        for (int i = 0; i < want && i < revealOrder.size(); i++) revealed[revealOrder.get(i)] = true;
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < shown.length(); i++) {
            char c = shown.charAt(i);
            if (c == ' ') b.append("   ");
            else if (!Character.isLetter(c)) b.append(c).append(' ');
            else b.append(revealed[i] ? c : '_').append(' ');
        }
        Component line = Component.literal(b.toString().trim()).withStyle(ChatFormatting.YELLOW);
        for (ServerPlayer p : active) if (!solved.contains(p.getUUID())) actionBar(p, line);
    }

    private void startJudging() {
        phase = Phase.JUDGING;
        bar.setName(Msg.t("koinegames.sayname.judging", "Κρίνουσιν οἱ κριταί…"));
        bar.setColor(BossEvent.BossBarColor.PURPLE);
        bar.setProgress(1f);

        Map<String, UUID> ids = new LinkedHashMap<>();
        Map<String, String> toJudge = new LinkedHashMap<>();
        Map<String, String> all = new LinkedHashMap<>();
        int n = 0;
        for (Map.Entry<UUID, String> e : answers.entrySet()) {
            String id = "a" + (++n);
            ids.put(id, e.getKey());
            all.put(id, e.getValue());
            if (!Answers.exact(e.getValue(), word.references())) toJudge.put(id, e.getValue());
        }
        Lexicon.Word current = word;
        int currentRound = round;
        JudgePanel.judge(current.english(), current.references(), toJudge)
            .exceptionally(e -> JudgePanel.local(current.references(), toJudge, List.of("?")))
            .thenAccept(v -> server.execute(() -> {
                if (!finished() && phase == Phase.JUDGING && round == currentRound) reveal(ids, all, toJudge, v);
            }));
    }

    private void reveal(Map<String, UUID> ids, Map<String, String> all, Map<String, String> judged, JudgePanel.Verdict v) {
        bar.removeAllPlayers();
        killDisplays();
        broadcast(Msg.t("koinegames.sayname.answer", "Τὸ ὄνομα· %1$s (%2$s)",
                Component.literal(word.lemma()).withStyle(ChatFormatting.GOLD), word.name())
            .withStyle(ChatFormatting.YELLOW));
        if (all.isEmpty()) {
            broadcast(Msg.t("koinegames.sayname.noanswers", "Οὐδεὶς ἀπεκρίθη.").withStyle(ChatFormatting.GRAY));
        } else {
            Map<String, Double> avg = new LinkedHashMap<>();
            for (String id : all.keySet()) avg.put(id, judged.containsKey(id) ? v.average(id) : 4.0);
            double best = avg.values().stream().mapToDouble(Double::doubleValue).max().orElse(0);
            for (String id : all.keySet()) {
                ServerPlayer p = server.getPlayerList().getPlayer(ids.get(id));
                String name = p != null ? p.getGameProfile().name() : playerNames.getOrDefault(ids.get(id), "?");
                double a = avg.get(id);
                boolean closest = all.size() > 1 && best >= 2 && a >= best - 0.05; // only when there is someone to beat
                int pts = (int) Math.round(a) + (closest ? 1 : 0);
                scores.merge(ids.get(id), pts, Integer::sum);
                MutableComponent line = Component.literal(name + " ").withStyle(ChatFormatting.WHITE)
                    .append(Component.literal("«" + all.get(id) + "» ").withStyle(ChatFormatting.AQUA))
                    .append(Component.literal(String.format(Locale.ROOT, "%.1f", a)).withStyle(ChatFormatting.YELLOW));
                if (judged.containsKey(id)) {
                    StringJoiner detail = new StringJoiner(" · ", " (", ")");
                    v.scores().getOrDefault(id, Map.of()).forEach((judge, s) -> detail.add(judge + " " + String.format(Locale.ROOT, "%.1f", s)));
                    line.append(Component.literal(detail.toString()).withStyle(ChatFormatting.GRAY));
                } else {
                    line.append(Component.literal(" ").append(Msg.t("koinegames.sayname.exact", "ἀκριβῶς")).withStyle(ChatFormatting.GREEN));
                }
                line.append(Component.literal(" +" + pts).withStyle(ChatFormatting.GREEN));
                if (closest) line.append(Component.literal(" ").append(Msg.t("koinegames.sayname.closest", "ἐγγύτατος")).withStyle(ChatFormatting.GOLD));
                broadcast(line);
                if (p != null) sound(p, closest ? SoundEvents.PLAYER_LEVELUP : SoundEvents.EXPERIENCE_ORB_PICKUP, 1.2f);
            }
        }
        if (!v.failed().isEmpty())
            broadcast(Msg.t("koinegames.sayname.failed", "Οὐκ ἀπεκρίθησαν οἱ κριταί· %s", String.join(", ", v.failed())).withStyle(ChatFormatting.DARK_GRAY));
        broadcast(scoreLine());
        phase = Phase.PAUSE;
        pauseLeft = PAUSE_TICKS;
    }

    /** Floats the item 2.5 blocks in front of the player's eyes, always facing them. */
    private void showItem(ServerPlayer p, String itemId) {
        Vec3 look = p.getLookAngle();
        Vec3 flat = new Vec3(look.x, 0, look.z);
        flat = flat.lengthSqr() < 1e-4 ? new Vec3(0, 0, 1) : flat.normalize();
        Vec3 at = p.getEyePosition().add(flat.scale(2.5)).add(0, 0.2, 0);
        run(String.format(Locale.ROOT,
            "execute in %s run summon minecraft:item_display %.3f %.3f %.3f {item:{id:\"%s\",count:1,components:{\"minecraft:custom_name\":\"?\"}},CustomName:\"?\",billboard:\"center\","
                + "brightness:{sky:15,block:15},Tags:[\"%s\"],transformation:{left_rotation:[0f,0f,0f,1f],"
                + "right_rotation:[0f,0f,0f,1f],translation:[0f,0f,0f],scale:[1.4f,1.4f,1.4f]}}",
            p.level().dimension().identifier(), at.x, at.y, at.z, itemId, TAG));
    }

    private void killDisplays() {
        run("kill @e[type=minecraft:item_display,tag=" + TAG + "]");
    }

    private void cleanUp() {
        bar.removeAllPlayers();
        killDisplays();
    }

    private void run(String command) {
        CommandSourceStack src = server.createCommandSourceStack().withSuppressedOutput();
        server.getCommands().performPrefixedCommand(src, command);
    }
}
