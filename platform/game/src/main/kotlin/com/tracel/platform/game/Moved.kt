package com.tracel.platform.game

import com.mojang.serialization.Codec
import net.minecraft.commands.arguments.blocks.BlockStateParser
import net.minecraft.core.HolderSet
import net.minecraft.core.RegistryAccess
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.nbt.CompoundTag
import net.minecraft.network.chat.Component
import net.minecraft.tags.TagKey
import net.minecraft.util.ProblemReporter
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.entity.SignText
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.dimension.DimensionType
import net.minecraft.world.level.material.PushReaction
import net.minecraft.world.level.storage.TagValueInput
import net.minecraft.world.level.storage.TagValueOutput
import net.minecraft.world.level.storage.ValueInput
import java.lang.reflect.Method

private val output = TagValueOutput::class.java.named("createWithContext", RegistryAccess::class.java)
private val input = TagValueInput::class.java.named("create", CompoundTag::class.java)
private val signs = SignText::class.java.run { runCatching { getField("CODEC") }.getOrElse { getField("DIRECT_CODEC") } }.get(null)
private val icicle = blockClass("IcicleBlock")
private val brittle = blockClass("BrittleIceBlock")
private val signLines = SignText::class.java.getMethod("getMessages", Boolean::class.java)
private val fireproof = DimensionType::class.java.getMethod("infiniburn")
private val parse = BlockStateParser::class.java.named("parseForBlock", Boolean::class.java) { it[1] == String::class.java }

internal fun tagOutput(registries: RegistryAccess): TagValueOutput =
    output.invoke(null, ProblemReporter.DISCARDING, registries) as TagValueOutput

internal fun tagInput(registries: RegistryAccess, tag: CompoundTag): ValueInput =
    input.invoke(null, ProblemReporter.DISCARDING, registries, tag) as ValueInput

internal fun blockState(data: String): BlockState =
    (parse.invoke(null, BuiltInRegistries.BLOCK, data, false) as BlockStateParser.BlockResult).blockState()

internal val POPS: PushReaction = PushReaction.entries.first { it.name == "POPPED" || it.name == "DESTROY" }

@Suppress("UNCHECKED_CAST")
internal val signCodec: Codec<SignText> get() = signs as Codec<SignText>

@Suppress("UNCHECKED_CAST")
internal val SignText.lines: List<Component>
    get() = when (val lines = signLines.invoke(this, false)) {
        is Array<*> -> lines.toList()
        else -> lines
    } as List<Component>

@Suppress("UNCHECKED_CAST")
internal fun BlockState.burnsForeverIn(dimension: DimensionType): Boolean = when (val kept = fireproof.invoke(dimension)) {
    is TagKey<*> -> `is`(kept as TagKey<Block>)
    else -> `is`(kept as HolderSet<Block>)
}

internal val Block.isIcicle: Boolean get() = icicle?.isInstance(this) == true

internal val Block.isBrittle: Boolean get() = brittle?.isInstance(this) == true

private fun blockClass(name: String): Class<*>? =
    runCatching { Class.forName("net.minecraft.world.level.block.$name") }.getOrNull()

private fun Class<*>.named(name: String, last: Class<*>, fits: (Array<Class<*>>) -> Boolean = { true }): Method =
    methods.first { it.name == name && it.parameterTypes.last().isAssignableFrom(last) && fits(it.parameterTypes) }
