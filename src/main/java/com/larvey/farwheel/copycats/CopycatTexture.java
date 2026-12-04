package com.larvey.farwheel.copycats;

import com.larvey.farwheel.DynamicModel;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBlockTextureOverrideEvent;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiEventParam;
import net.minecraft.util.FastColor;
import net.minecraft.world.level.block.state.BlockState;

/** Supplies the default sprite when DH only knows the copycat state. */
public class CopycatTexture extends DhApiBlockTextureOverrideEvent {
	@Override
	public void onBlockTextureOverridden(DhApiEventParam<EventParam> event) {
		var wrapper = event.value.getBlockStateWrapper();
		if (!DynamicModel.isVariant(wrapper) && wrapper.getWrappedMcObject() instanceof BlockState state && CopycatsFixes.takesOver(state)) {
			int[] pixels = CopycatsFixes.DEFAULT_MATERIAL.get(state).pixels();
			for (int u = 0; u < 16; u++) {
				for (int v = 0; v < 16; v++) {
					int color = pixels[v * 16 + u];
					event.value.setColor(u, v, FastColor.ARGB32.alpha(color), FastColor.ARGB32.red(color), FastColor.ARGB32.green(color), FastColor.ARGB32.blue(color));
				}
			}
		}
	}
}
