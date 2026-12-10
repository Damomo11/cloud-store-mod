package fi.dy.masa.litematica.materials;

import com.google.common.collect.ImmutableList;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;

public final class MaterialCache {
    private static final MaterialCache cache=new MaterialCache();
    public static MaterialCache getInstance(){return cache;}
    public ItemStack getRequiredBuildItemForState(BlockState state){return state.getBlock().asItem().getDefaultInstance();}
    public ImmutableList<ItemStack> getItems(BlockState state){return ImmutableList.of(getRequiredBuildItemForState(state));}
}
