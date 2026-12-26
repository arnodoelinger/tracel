package com.tracel.platform.game.item

import net.minecraft.server.level.ServerLevel
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.crafting.AbstractCookingRecipe
import net.minecraft.world.item.crafting.RecipeManager
import net.minecraft.world.item.crafting.SingleRecipeInput
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity
import net.minecraft.world.level.block.entity.BrewingStandBlockEntity
import java.util.*

// Another one after every reload
private val known = Collections.synchronizedMap(WeakHashMap<RecipeManager, Cooking>())

private const val FUEL = 1
private const val COOKED = 2
private const val INGREDIENT = 3

internal const val BREWING_FUEL = 4

private class Cooking(recipes: RecipeManager) {
    private val all = recipes.recipes.mapNotNull { it.value() as? AbstractCookingRecipe }
    private val results = all.mapTo(HashSet()) { it.assemble(SingleRecipeInput(ItemStack.EMPTY)).item }

    fun takes(stack: ItemStack): Boolean = all.any { it.input().test(stack) }
    fun makes(stack: ItemStack): Boolean = stack.item in results
}

/**
 * Where [stack] goes in a furnace.
 */
internal fun AbstractFurnaceBlockEntity.slotFor(stack: ItemStack): Int {
    val recipes = (level as ServerLevel).recipeAccess()
    val cooking = known.getOrPut(recipes) { Cooking(recipes) }
    return when {
        canPlaceItem(FUEL, stack) && !cooking.takes(stack) -> FUEL
        cooking.makes(stack) -> COOKED
        else -> 0
    }
}

/**
 * Where [stack] may go in a brewing stand.
 */
internal fun BrewingStandBlockEntity.slotsFor(stack: ItemStack): List<Int> =
    listOf(BREWING_FUEL, INGREDIENT).firstOrNull { canPlaceItem(it, stack) }?.let(::listOf) ?: (0..<INGREDIENT).toList()
