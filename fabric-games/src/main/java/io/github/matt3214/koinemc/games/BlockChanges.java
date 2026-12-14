package io.github.matt3214.koinemc.games;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/** Blocks an arena mode changed, so the world can be put back exactly when the session ends. */
final class BlockChanges {
    private final ServerLevel level;
    private final LinkedHashMap<BlockPos, BlockState> originals = new LinkedHashMap<>();

    BlockChanges(ServerLevel level) {
        this.level = level;
    }

    ServerLevel level() { return level; }

    void set(BlockPos pos, BlockState state) {
        BlockPos key = pos.immutable();
        originals.putIfAbsent(key, level.getBlockState(key));
        level.setBlock(key, state, Block.UPDATE_CLIENTS);
    }

    boolean touched(BlockPos pos) {
        return originals.containsKey(pos);
    }

    /** Restores every changed block, newest first. */
    void restore() {
        List<Map.Entry<BlockPos, BlockState>> list = new ArrayList<>(originals.entrySet());
        Collections.reverse(list);
        for (Map.Entry<BlockPos, BlockState> e : list) level.setBlock(e.getKey(), e.getValue(), Block.UPDATE_CLIENTS);
        originals.clear();
    }
}
