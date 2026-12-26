package com.tracel.platform.fabric

import com.tracel.platform.common.api.ApiHost
import com.tracel.platform.common.command.tree.Permission
import com.tracel.platform.mod.loader.Loader
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry
import net.fabricmc.fabric.api.attachment.v1.AttachmentType
//? if >=26.4 {
import net.fabricmc.fabric.api.permission.v1.PermissionPredicates
//?}
import net.fabricmc.loader.api.FabricLoader
import net.fabricmc.loader.api.metadata.ModMetadata
import net.minecraft.commands.CommandSourceStack
import net.minecraft.core.UUIDUtil
import net.minecraft.resources.Identifier
import net.minecraft.world.entity.Entity
import java.nio.file.Path
import java.util.*
import java.util.function.Predicate

/**
 * [Loader] of `Fabric`.
 */
internal object FabricLoads : Loader {
    private val about: ModMetadata = FabricLoader.getInstance().getModContainer("tracel").orElseThrow().metadata

    private val madeBy: AttachmentType<UUID> =
        AttachmentRegistry.createPersistent(Identifier.fromNamespaceAndPath("tracel", "made_by"), UUIDUtil.STRING_CODEC)

    override val version: String get() = about.version.friendlyString
    override val authors: List<String> get() = about.authors.map { it.name }
    override val configs: Path get() = FabricLoader.getInstance().configDir
    override val mods: ApiHost get() = FabricMods

    override fun may(source: CommandSourceStack, permission: Permission): Boolean = FabricRights.may(source.permissionContext, permission)

    //? if >=26.4 {
    override fun asking(check: ((Permission) -> Boolean) -> Boolean): Predicate<CommandSourceStack> =
        PermissionPredicates.custom({ who -> check { FabricRights.may(who, it) } }, false)
    //?} else {
    /*override fun asking(check: ((Permission) -> Boolean) -> Boolean): Predicate<CommandSourceStack> =
        Predicate { who -> check { may(who, it) } }
    *///?}

    override fun marked(entity: Entity): UUID? = entity.getAttached(madeBy)

    override fun mark(entity: Entity, by: UUID) {
        val _ = entity.setAttached(madeBy, by)
    }
}
