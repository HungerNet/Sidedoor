package com.ifamishedx.sidedoor.fabric;

import com.ifamishedx.sidedoor.client.Sidedoor;
import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;

/** The settings button in Mod Menu. Loaded only if Mod Menu is installed. */
public final class ModMenuIntegration implements ModMenuApi {

    @Override
    public ConfigScreenFactory<?> getModConfigScreenFactory() {
        return parent -> Sidedoor.get().settingsScreen(parent);
    }
}
