package com.ifamishedx.backchannel.client.mixin;

import com.ifamishedx.backchannel.common.ConsoleService;
import net.minecraft.client.CommandHistory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Minecraft writes every command to {@code command_history.txt}. Keeps those with a password or
 * token out of it. They stay available with the arrow keys until the game closes.
 */
@Mixin(CommandHistory.class)
public abstract class CommandHistoryMixin {

    @Inject(method = "addCommand", at = @At("HEAD"), cancellable = true)
    private void backchannel$skipSecrets(String command, CallbackInfo info) {
        if (ConsoleService.containsSecret(command)) info.cancel();
    }
}
