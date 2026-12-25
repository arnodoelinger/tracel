package com.tracel.platform.fabric.command

import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.tracel.platform.common.command.tree.Branch
import com.tracel.platform.common.command.tree.ROOTS
import com.tracel.platform.common.command.tree.brigadier
//? if >=26.4 {
import net.fabricmc.fabric.api.permission.v1.PermissionPredicates
//?}
import net.minecraft.commands.CommandSourceStack

/**
 * Registers `/tracel` and its short name.
 */
internal fun registerCommands(dispatcher: CommandDispatcher<CommandSourceStack>, tree: Branch) {
    val root = dispatcher.register(brigadier(
        root = { tree },
        caller = ::FabricCaller,
        //? if >=26.4 {
        // The game wants to know its checks since it sends the tree without asking us
        allow = { check -> PermissionPredicates.custom({ who -> check(who::may) }, false) },
        //?}
    ))
    for (name in ROOTS.drop(1)) {
        // A redirect would not run the bare command
        val short = LiteralArgumentBuilder.literal<CommandSourceStack>(name).requires(root.requirement).executes(root.command)
        root.children.forEach(short::then)
        dispatcher.register(short)
    }
}
