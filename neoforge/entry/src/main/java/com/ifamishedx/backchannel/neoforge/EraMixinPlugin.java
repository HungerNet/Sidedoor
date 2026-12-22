package com.ifamishedx.backchannel.neoforge;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.loading.FMLLoader;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/** Lists the mixins of the build for the running Minecraft version, and none for the others. */
public final class EraMixinPlugin implements IMixinConfigPlugin {

    private boolean current;

    @Override
    public void onLoad(String mixinPackage) {
        // The mixins are for client classes, which a dedicated server with this jar does not have.
        current = FMLLoader.getCurrent().getDist() == Dist.CLIENT && mixinPackage.contains(".neoforge." + Era.CURRENT + ".");
    }

    @Override
    public List<String> getMixins() {
        return current ? List.of("CommandHistoryMixin", "CommandSuggestionsMixin") : List.of();
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        return true;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
}
