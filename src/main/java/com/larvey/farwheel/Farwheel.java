package com.larvey.farwheel;

import com.larvey.farwheel.copycats.CopycatColor;
import com.larvey.farwheel.copycats.CopycatTexture;
import com.mojang.logging.LogUtils;
import com.seibel.distanthorizons.api.DhApi;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBlockColorOverrideEvent;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBlockModelOverrideEvent;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBlockStateWrapperCreatedEvent;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBlockTextureOverrideEvent;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiEventParam;
import net.minecraft.client.Minecraft;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.config.ModConfigEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.event.TextureAtlasStitchedEvent;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.common.NeoForge;
import org.slf4j.Logger;

@Mod(value = Farwheel.MOD_ID, dist = Dist.CLIENT)
public class Farwheel {
	public static final String MOD_ID = "farwheel";
	static final Logger LOGGER = LogUtils.getLogger();

	/** Sets up the config and hooks into DH */
	public Farwheel(IEventBus modBus, ModContainer container) {
		container.registerConfig(ModConfig.Type.CLIENT, Config.SPEC);
		container.registerExtensionPoint(IConfigScreenFactory.class, ConfigurationScreen::new);
		// Tell DH to reload LODs when settings change
		modBus.addListener((ModConfigEvent.Reloading event) -> Minecraft.getInstance().execute(Farwheel::reloadModels));
		modBus.addListener((TextureAtlasStitchedEvent event) -> DynamicModel.atlasStitched(event.getAtlas()));
		modBus.addListener((RegisterClientReloadListenersEvent event) ->
			event.registerReloadListener((ResourceManagerReloadListener) resources -> reloadModels()));
		NeoForge.EVENT_BUS.addListener(DynamicModels::onChunkLoad);
		NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, DynamicModels::onChunkUnload);
		NeoForge.EVENT_BUS.addListener(DynamicModels::onLevelUnload);
		NeoForge.EVENT_BUS.addListener(DynamicModels::tick);
		DhApi.events.bind(DhApiBlockStateWrapperCreatedEvent.class, new BlockStateRules());
		DhApi.events.bind(DhApiBlockModelOverrideEvent.class, new ModelOverride());
		DhApi.events.bind(DhApiBlockTextureOverrideEvent.class, new DhApiBlockTextureOverrideEvent() {
			@Override
			public void onBlockTextureOverridden(DhApiEventParam<EventParam> event) {
				DynamicModel.overrideTexture(event.value);
			}
		});
		if (ModList.get().isLoaded("copycats")) {
			DhApi.events.bind(DhApiBlockTextureOverrideEvent.class, new CopycatTexture());
			DhApi.events.bind(DhApiBlockColorOverrideEvent.class, new CopycatColor());
		}
	}

	private static void reloadModels() {
		DynamicModels.resourcesReloaded();
		// In the main menu DH has no world and skips its registry clear.
		if (DhApi.Delayed.renderProxy == null || !DhApi.Delayed.renderProxy.clearRenderDataCache().success) {
			DynamicModel.clearRenderCache();
		}
	}
}
