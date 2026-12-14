package com.tracel.platform.paper.command.brigadier

import com.mojang.brigadier.builder.ArgumentBuilder
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import io.papermc.paper.command.brigadier.CommandSourceStack

/**
 * Adds what [block] builds, each branch usable only while [open] holds on top of its own requirement.
 */
internal fun LiteralArgumentBuilder<CommandSourceStack>.gated(
    open: () -> Boolean,
    block: LiteralArgumentBuilder<CommandSourceStack>.() -> Unit,
) {
    for (child in GateBuilder(open).apply(block).arguments) then(child)
}

// Requirements are sealed once a child is built, so the gate goes on before it is
private class GateBuilder(private val open: () -> Boolean) : LiteralArgumentBuilder<CommandSourceStack>("gate") {
    override fun getThis(): LiteralArgumentBuilder<CommandSourceStack> = this

    override fun then(argument: ArgumentBuilder<CommandSourceStack, *>): LiteralArgumentBuilder<CommandSourceStack> {
        val own = argument.requirement
        argument.requires { open() && own.test(it) }
        return super.then(argument)
    }
}
