package com.tracel.platform.common.server.classes

import com.tracel.annotations.Unstable

/**
 * Server classes `Tracel` reaches into.
 */
@Unstable
public enum class ServerClass(public val className: String) {
    CRAFT_SERVER("org.bukkit.craftbukkit.CraftServer"),
    CRAFT_WORLD("org.bukkit.craftbukkit.CraftWorld"),
    SERVER_LEVEL("net.minecraft.server.level.ServerLevel"),
    LEVEL("net.minecraft.world.level.Level"),
    CHUNK_SOURCE("net.minecraft.server.level.ServerChunkCache"),
    CHUNK_MAP("net.minecraft.server.level.ChunkMap"),
    LIGHT("net.minecraft.server.level.ThreadedLevelLightEngine"),
    CHUNK_ACCESS("net.minecraft.world.level.chunk.ChunkAccess"),
    LEVEL_CHUNK("net.minecraft.world.level.chunk.LevelChunk"),
    SECTION("net.minecraft.world.level.chunk.LevelChunkSection"),
    BLOCK_STATE("net.minecraft.world.level.block.state.BlockState"),
    STATE_BASE($$"net.minecraft.world.level.block.state.BlockBehaviour$BlockStateBase"),
    CRAFT_DATA("org.bukkit.craftbukkit.block.data.CraftBlockData"),
    HEIGHTMAP("net.minecraft.world.level.levelgen.Heightmap"),
    HEIGHTMAP_TYPES($$"net.minecraft.world.level.levelgen.Heightmap$Types"),
    CHUNK_POS("net.minecraft.world.level.ChunkPos"),
    CHUNK_HOLDER("net.minecraft.server.level.ChunkHolder"),
    BLOCK_POS("net.minecraft.core.BlockPos"),
    MUTABLE_BLOCK_POS($$"net.minecraft.core.BlockPos$MutableBlockPos"),
    POI_TYPES("net.minecraft.world.entity.ai.village.poi.PoiTypes"),
    POI_MANAGER("net.minecraft.world.entity.ai.village.poi.PoiManager"),
    POI_SECTION("net.minecraft.world.entity.ai.village.poi.PoiSection"),
    POI_RECORD("net.minecraft.world.entity.ai.village.poi.PoiRecord"),
    HOLDER("net.minecraft.core.Holder"),
    SECTION_POS("net.minecraft.core.SectionPos"),
    CONTAINER("net.minecraft.world.level.chunk.PalettedContainer"),
    CONTAINER_DATA($$"net.minecraft.world.level.chunk.PalettedContainer$Data"),
    PALETTE("net.minecraft.world.level.chunk.Palette"),
    PALETTE_RESIZE("net.minecraft.world.level.chunk.PaletteResize"),
    BIT_STORAGE("net.minecraft.util.BitStorage"),
    FLUID_STATE("net.minecraft.world.level.material.FluidState"),
    COLLISIONS("ca.spottedleaf.moonrise.patches.collisions.CollisionUtil"),
    LIGHT_ENGINE("net.minecraft.world.level.lighting.LightEngine"),
    CRAFT_ENTITY("org.bukkit.craftbukkit.entity.CraftEntity"),
    CRAFT_DAMAGE("org.bukkit.craftbukkit.damage.CraftDamageSource"),
    CRAFT_INVENTORY("org.bukkit.craftbukkit.inventory.CraftInventory"),
    CRAFT_ITEM("org.bukkit.craftbukkit.inventory.CraftItemStack"),
    CRAFT_TILE("org.bukkit.craftbukkit.block.CraftBlockEntityState"),
    BLOCK_STATE_PARSER("net.minecraft.commands.arguments.blocks.BlockStateParser"),

    ;

    /**
     * The class itself. Throws on a server that does not have it, which
     * turns the section paste off.
     */
    public fun load(): Class<*> = Class.forName(className)
}
