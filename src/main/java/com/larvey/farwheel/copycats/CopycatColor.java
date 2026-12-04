package com.larvey.farwheel.copycats;

import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBlockColorOverrideEvent;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiEventParam;
import net.minecraft.util.FastColor;
import net.minecraft.world.level.block.state.BlockState;

/** Supplies an average color when DH only knows the copycat state. */
public class CopycatColor extends DhApiBlockColorOverrideEvent {
	@Override
	public void onBlockColorOverridden(DhApiEventParam<EventParam> event) {
		if (event.value.getBlockStateWrapper().getWrappedMcObject() instanceof BlockState state && CopycatsFixes.takesOver(state)) {
			int color = CopycatsFixes.DEFAULT_MATERIAL.get(state).color();
			if (color != 0) {
				event.value.setColor(255, FastColor.ARGB32.red(color), FastColor.ARGB32.green(color), FastColor.ARGB32.blue(color));
			}
		}
	}
}
