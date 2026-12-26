package com.tracel.platform.common.server.classes

import com.tracel.api.Unstable

/**
 * Server classes `Tracel` reaches into.
 *
 * None of this is `Paper` API. A Minecraft update that moves or renames one is fixed here.
 */
@Unstable
public enum class ServerClass(public val className: String) {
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
    BLOCK_ENTITY("net.minecraft.world.level.block.entity.BlockEntity"),
    COMPOUND_TAG("net.minecraft.nbt.CompoundTag"),
    CRAFT_BLOCK("org.bukkit.craftbukkit.block.CraftBlock"),
    CONTAINER("net.minecraft.world.level.chunk.PalettedContainer"),
    CONTAINER_DATA($$"net.minecraft.world.level.chunk.PalettedContainer$Data"),
    PALETTE("net.minecraft.world.level.chunk.Palette"),
    PALETTE_RESIZE("net.minecraft.world.level.chunk.PaletteResize"),
    BIT_STORAGE("net.minecraft.util.BitStorage"),
    FLUID_STATE("net.minecraft.world.level.material.FluidState"),
    COLLISIONS("ca.spottedleaf.moonrise.patches.collisions.CollisionUtil"),
    LIGHT_ENGINE("net.minecraft.world.level.lighting.LightEngine"),
    CRAFT_ENTITY("org.bukkit.craftbukkit.entity.CraftEntity"),
    CRAFT_PLAYER("org.bukkit.craftbukkit.entity.CraftPlayer"),
    ENTITY("net.minecraft.world.entity.Entity"),
    ENTITY_DATA("net.minecraft.network.syncher.SynchedEntityData"),
    SERVER_PLAYER("net.minecraft.server.level.ServerPlayer"),
    COMMON_LISTENER("net.minecraft.server.network.ServerCommonPacketListenerImpl"),
    PACKET("net.minecraft.network.protocol.Packet"),
    ADD_ENTITY("net.minecraft.network.protocol.game.ClientboundAddEntityPacket"),
    SET_ENTITY_DATA("net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket"),
    REMOVE_ENTITIES("net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket"),
    BUNDLE("net.minecraft.network.protocol.game.ClientboundBundlePacket"),
    FLUIDS("net.minecraft.world.level.material.Fluids"),
    FLUID("net.minecraft.world.level.material.Fluid"),
    LEVEL_READER("net.minecraft.world.level.LevelReader"),
    CRAFT_NUMBERS("org.bukkit.craftbukkit.util.CraftMagicNumbers"),
    POURING_ITEM("net.minecraft.world.item.DispensibleContainerItem"),
    SPAWN_EGG_ITEM("net.minecraft.world.item.SpawnEggItem"),
    MOB_BUCKET_ITEM("net.minecraft.world.item.MobBucketItem"),
    BLOCK_STATE_PARSER("net.minecraft.commands.arguments.blocks.BlockStateParser"),
    BLOCK_GETTER("net.minecraft.world.level.BlockGetter"),
    WAY_FINDER("net.minecraft.world.level.pathfinder.WalkNodeEvaluator"),

    ;

    /**
     * The class itself. Throws on a server that does not have it, which
     * turns the section paste off.
     */
    public fun load(): Class<*> = Class.forName(className)
}
