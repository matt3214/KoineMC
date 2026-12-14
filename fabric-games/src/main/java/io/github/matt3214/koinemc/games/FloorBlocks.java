package io.github.matt3214.koinemc.games;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Blocks that can make a Block Party floor: a full solid cube you can hold, that doesn't
 * fall, hurt or explode. Also dumps the list (KOINEGAMES_DUMP_BLOCKS=path) for the
 * offline Jev category job in tools/blockparty_categories.py.
 */
final class FloorBlocks {
    static final Set<String> EXCLUDED = Set.of(
        "barrier", "bedrock", "command_block", "chain_command_block", "repeating_command_block",
        "structure_block", "jigsaw", "test_block", "test_instance_block", "tnt", "magma_block",
        "spawner", "trial_spawner", "vault", "reinforced_deepslate", "end_portal_frame", "light",
        "budding_amethyst", "sculk_shrieker", "sculk_catalyst", "respawn_anchor", "bee_nest", "beehive",
        "dispenser", "dropper", "observer", "crafter", "piston", "sticky_piston", "slime_block",
        "frosted_ice", "ice", "petrified_oak_slab", "creaking_heart");

    private FloorBlocks() {}

    static boolean ok(Block block) {
        String path = BuiltInRegistries.BLOCK.getKey(block).getPath();
        if (!BuiltInRegistries.BLOCK.getKey(block).getNamespace().equals("minecraft")) return false;
        if (EXCLUDED.contains(path) || path.startsWith("infested_")) return false;
        if (block.asItem() == Items.AIR || block instanceof FallingBlock) return false;
        BlockState s = block.defaultBlockState();
        return s.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
    }

    static void dumpIfAsked() {
        String out = System.getenv("KOINEGAMES_DUMP_BLOCKS");
        if (out == null || out.isBlank()) return;
        List<String> lines = new ArrayList<>();
        for (Block b : BuiltInRegistries.BLOCK) if (ok(b)) lines.add(BuiltInRegistries.BLOCK.getKey(b).getPath());
        try {
            Files.write(Path.of(out), lines, StandardCharsets.UTF_8);
            KoineGames.LOG.info("Koine Games: wrote {} floor blocks to {}", lines.size(), out);
        } catch (Exception e) {
            KoineGames.LOG.error("Could not dump floor blocks", e);
        }
    }
}
