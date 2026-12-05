<div align="center">
<img width="256" height="256" alt="Farwheel_icon" src="https://github.com/user-attachments/assets/0202de40-5951-4824-8e76-83e58df37281" />

<h1>Farwheel</h1>
<h6><a href="https://github.com/Engine-Room/Flywheel">Flywheel</a> → <a href="https://gitlab.com/distant-horizons-team/distant-horizons/">Distant Horizons</a> block model compatibility layer</h6>
<a href="/LICENSE"><img src="https://img.shields.io/github/license/LarveyOfficial/Farwheel" alt="License"></a>
<a href="https://modrinth.com/mod/farwheel"><img src="https://img.shields.io/modrinth/dt/farwheel?logo=modrinth" alt="Modrinth downloads"></a>
<a href="https://www.curseforge.com/minecraft/mc-mods/farwheel"><img src="https://img.shields.io/curseforge/dt/1815843?logo=curseforge" alt="Curseforge downloads"></a>


<br>
<br>
</div>

### About

A compatibility layer between Flywheel model rendering and Distant Horizons block model rendering allowing for blocks and models rendered by Flywheel like those from Create and Vanillin to properly render in LODs


### Features
- Quad merging to lower quad counts on large models like large water wheels
- Extra fixes for Create and Copycats+ for the following blocks
  - Peculiar Bell and Haunted Bell
  - Fluid Pipes
  - Fluid Tanks
  - Harvesters
  - Mechanical Rollers
  - Mechanical Saws
  - Andesite, Copper, Glass, Brass, and Train doors
  - Spouts
  - Steam Engine
  - Steam Whistle
  - Straight Train rails
  - Belts
  - Copycats+ blocks
- Dynamic LOD materials for models that supply NeoForge model data. Farwheel uses the block's baked quads, so a copycat keeps its shape and can show different materials on separate parts and faces.

### Dynamic materials

Farwheel samples the client model at the block's actual position, using its model data, render layers, sprites, UVs and tint. Sampling runs in short client time slices and compression runs on a worker. Identical geometry and materials reuse the same encoded appearance. The same path handles materials supplied by Minecraft, Create, other mods and resource packs. Copycats+ and Create are optional at runtime.

Distant Horizons stores each captured appearance in its existing block-state palette. Identical appearances can share an entry, and changing a material queues a chunk update even when the Minecraft block state stays the same. Existing LODs acquire dynamic materials when their chunks are seen again. Farwheel evicts older baked appearances from its bounded cache and can bake them again from the palette on demand. A resource reload rebuilds the LOD textures from the current atlases and recaptures loaded chunks. Changes to model geometry or to the selection of connected textures are captured when the block is next loaded. Farwheel uses the base model when capture is unavailable or a model exceeds the palette entry limits.

Distant Horizons 3.4 draws block models at its highest LOD detail. Coarser LODs use projected face textures and a representative color. Texture cutouts are preserved in textured LODs. Transparency is limited by DH's block-level opacity, and DH's model API has no per-quad emissive channel. Features implemented solely in custom shaders or renderers need a baked-quad representation to appear. Server-supplied LODs without client model data use the base appearance until DH accepts a local chunk update.

### Building

Use Java 21 and the Gradle wrapper. Place the [Distant Horizons 3.4.0](https://www.curseforge.com/minecraft/mc-mods/distant-horizons/files/10023969) and [Copycats+ 3.0.11](https://modrinth.com/mod/copycats/version/zLlVJXf0) NeoForge JARs for Minecraft 1.21.1 in `run/mods`, with the filenames in `build.gradle`. Run `./gradlew build` or `gradlew.bat build` on Windows. The JAR is written to `build/libs`.

### Checking in game

1. In a NeoForge 1.21.1 world with DH block models and textures enabled, place adjacent copycats with the same shape. Apply vanilla, Create and third-party materials, including a log and stained glass. Leave one copycat unpainted. Use a double copycat slab to check two materials on one block.
2. Lower the vanilla render distance. Give Farwheel time to capture the blocks while their chunks are loaded, especially in dense builds. A quick flyby can leave some chunks showing their base materials until the next visit. Step outside vanilla range while keeping the blocks in DH's near LOD range. Check the original shape, the two halves of the slab, the log end grain, the tint and glass. Return, change one applied material and check its LOD again.
3. Walk out of chunk range, return, then reopen the world from a fresh client. Reload resource packs with a pack that changes one of the source textures and compare the appearance again.
4. Repeat with Copycats+ removed in a separate world. Check the existing Create and Flywheel models, such as a cogwheel or water wheel.
