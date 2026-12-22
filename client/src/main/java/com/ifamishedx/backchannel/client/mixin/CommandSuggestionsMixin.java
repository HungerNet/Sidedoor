package com.ifamishedx.backchannel.client.mixin;

import com.ifamishedx.backchannel.client.Backchannel;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.CommandSuggestions;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.concurrent.CompletableFuture;

/** In console mode, chat without a slash is a command too: completes it like one. */
@Mixin(CommandSuggestions.class)
public abstract class CommandSuggestionsMixin {

    @Shadow @Final private Minecraft minecraft;
    @Shadow @Final private Screen screen;
    @Shadow @Final private EditBox input;
    @Shadow private CompletableFuture<Suggestions> pendingSuggestions;
    @Shadow private boolean allowSuggestions;
    @Shadow private boolean keepSuggestions;

    @Shadow public abstract void showSuggestions(boolean narrateFirst);

    @Inject(method = "updateCommandInfo", at = @At("RETURN"))
    private void backchannel$suggestConsoleCommands(CallbackInfo info) {
        Backchannel mod = Backchannel.get();
        if (mod == null || keepSuggestions || !(screen instanceof ChatScreen)) return;
        String text = input.getValue().substring(0, input.getCursorPosition());
        if (!mod.completesChat(input.getValue()) || !mod.completesChat(text)) return;
        CompletableFuture<Suggestions> suggestions = mod.suggest(new SuggestionsBuilder(text, 0));
        pendingSuggestions = suggestions;
        suggestions.thenAcceptAsync(result -> {
            // As for commands: on their own if the player has that option on, else when Tab is pressed.
            if (pendingSuggestions == suggestions && allowSuggestions && minecraft.options.autoSuggestions().get()) showSuggestions(false);
        }, minecraft);
    }
}
