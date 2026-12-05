package net.minecraft.client.multiplayer;
import net.minecraft.world.level.ClipContext;import net.minecraft.world.phys.BlockHitResult;import net.minecraft.core.BlockPos;
public class ClientLevel {public boolean loaded=true;public BlockHitResult result;public ClipContext lastRay;public boolean hasChunkAt(BlockPos p){return loaded;}public BlockHitResult clip(ClipContext ray){lastRay=ray;return result;}}
