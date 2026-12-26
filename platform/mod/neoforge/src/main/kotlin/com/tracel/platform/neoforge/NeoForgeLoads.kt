package com.tracel.platform.neoforge

//? if >=26.4 {
import net.neoforged.neoforge.server.permission.handler.NeoPermissionProviderCheck
//?}
import com.tracel.platform.common.api.ApiHost
import com.tracel.platform.common.command.tree.Permission
import com.tracel.platform.mod.loader.Loader
import net.minecraft.commands.CommandSourceStack
import net.minecraft.core.UUIDUtil
import net.minecraft.world.entity.Entity
import net.neoforged.bus.api.IEventBus
import net.neoforged.fml.ModList
import net.neoforged.fml.loading.FMLPaths
import net.neoforged.neoforge.attachment.AttachmentType
import net.neoforged.neoforge.registries.DeferredRegister
import net.neoforged.neoforge.registries.NeoForgeRegistries
import java.nio.file.Path
import java.util.*
import java.util.function.Predicate
import java.util.function.Supplier

/**
 * [Loader] of `NeoForge`.
 */
@Suppress("TYPE_MISMATCH_BASED_ON_JAVA_ANNOTATIONS")
internal object NeoForgeLoads : Loader {
    private val about get() = ModList.get().getModContainerById("tracel").orElseThrow().modInfo
    private val marks = DeferredRegister.create(NeoForgeRegistries.Keys.ATTACHMENT_TYPES, "tracel")

    private val madeBy = marks.register("made_by", Supplier {
        AttachmentType.builder(Supplier { UUID(0, 0) }).serialize(UUIDUtil.STRING_CODEC.fieldOf("by")).build()
    })

    override val version: String get() = about.version.toString()
    override val authors: List<String>
        get() = about.config.getConfigElement<String>("authors").map(::listOf).orElse(emptyList())
    override val configs: Path get() = FMLPaths.CONFIGDIR.get()
    override val mods: ApiHost get() = NeoForgeMods

    fun register(ours: IEventBus) = marks.register(ours)

    override fun may(source: CommandSourceStack, permission: Permission): Boolean =
        NeoForgeRights.may(source, permission)

    //? if >=26.4 {
    override fun asking(check: ((Permission) -> Boolean) -> Boolean): Predicate<CommandSourceStack> =
        NeoPermissionProviderCheck { who -> check { NeoForgeRights.may(who, it) } }
    //?} else {
    /*override fun asking(check: ((Permission) -> Boolean) -> Boolean): Predicate<CommandSourceStack> =
        Predicate { who -> check { may(who, it) } }
    *///?}

    override fun marked(entity: Entity): UUID? = entity.getExistingData(madeBy).orElse(null)

    override fun mark(entity: Entity, by: UUID) {
        val _ = entity.setData(madeBy, by)
    }
}
