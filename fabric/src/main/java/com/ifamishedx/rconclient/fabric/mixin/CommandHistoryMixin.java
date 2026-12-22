package com.ifamishedx.rconclient.fabric.mixin;

import net.minecraft.client.CommandHistory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Minecraft writes every command to {@code command_history.txt}. Keeps
 * {@code /rcon parameter <host> <port> <password>} out of it: that would store the password in
 * plain text. The command stays available with the arrow keys until the game closes.
 */
@Mixin(CommandHistory.class)
public abstract class CommandHistoryMixin {

    @Inject(method = "addCommand", at = @At("HEAD"), cancellable = true)
    private void rconclient$skipPassword(String command, CallbackInfo info) {
        if (command.stripLeading().startsWith("/rcon parameter ")) info.cancel();
    }
}
