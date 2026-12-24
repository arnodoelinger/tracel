package com.tracel.codegen

import com.google.devtools.ksp.processing.*
import com.google.devtools.ksp.symbol.KSAnnotated
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.Modifier
import com.squareup.kotlinpoet.*
import com.squareup.kotlinpoet.ksp.addOriginatingKSFile
import com.squareup.kotlinpoet.ksp.toTypeName
import com.squareup.kotlinpoet.ksp.writeTo

private val BLOCK_POS = ClassName("com.tracel.engine.model.world", "BlockPos")
private val HOLDER_ID = ClassName("com.tracel.engine.model.holder", "HolderId")
private val WORLD_OF = MemberName("com.tracel.platform.paper.bukkit.world", "worldOf")
private val THROTTLED_CALL = MemberName("com.tracel.platform.paper.services.monitoring", "throttled")
private val WITH_CONTEXT = MemberName("kotlinx.coroutines", "withContext")

private const val THROTTLED = "com.tracel.annotations.Throttled"
private const val RESTORING = "com.tracel.annotations.Restoring"
private const val THROTTLE = "com.tracel.platform.paper.services.monitoring.Throttle"
private const val WORLD = "org.bukkit.World"

/**
 * Provider.
 */
public class ThrottledProcessorProvider : SymbolProcessorProvider {
    override fun create(environment: SymbolProcessorEnvironment): SymbolProcessor =
        ThrottledProcessor(environment.codeGenerator, environment.logger)
}

/**
 * Writes, for each `@Throttled` job taking `(throttle, world, ...)`, the twin taking `(at, ...)` that
 * puts it on the region and the tick budget; `@Restoring` also raises the self-write flag.
 *
 * `schedulers`, `governor` and `selfManagedWorld` are the receiver's.
 */
public class ThrottledProcessor(
    private val codeGenerator: CodeGenerator,
    private val logger: KSPLogger,
) : SymbolProcessor {
    override fun process(resolver: Resolver): List<KSAnnotated> {
        for (job in resolver.getSymbolsWithAnnotation(THROTTLED).filterIsInstance<KSFunctionDeclaration>()) {
            val problem = problemWith(job)
            if (problem != null) logger.error("@Throttled function \"${job.simpleName.asString()}\" $problem.", job) else write(job)
        }
        return emptyList()
    }

    private fun problemWith(job: KSFunctionDeclaration): String? {
        fun typeOf(index: Int) = job.parameters.getOrNull(index)?.type?.resolve()?.declaration?.qualifiedName?.asString()
        return when {
            job.parentDeclaration != null -> "must be top level"
            Modifier.SUSPEND !in job.modifiers -> "must be suspend"
            job.typeParameters.isNotEmpty() -> "must not be generic"
            typeOf(0) != THROTTLE || typeOf(1) != WORLD -> "must take (throttle: Throttle, world: World) first"
            job.parameters.any { it.name?.asString() == "at" } -> "must not have a parameter called at"
            else -> null
        }
    }

    private fun write(job: KSFunctionDeclaration) {
        val name = job.simpleName.asString()
        val rest = job.parameters.drop(2)
        val twin = FunSpec.builder(name)
            .addModifiers(KModifier.INTERNAL, KModifier.SUSPEND)
            .addParameter("at", BLOCK_POS)
            .addKdoc("[%L] on the thread that owns the chunk at [at], inside the tick's budget.", name)
        job.extensionReceiver?.let { twin.receiver(it.toTypeName()) }
        for (p in rest) twin.addParameter(p.name!!.asString(), p.type.toTypeName())
        val args = (listOf("throttle", "world") + rest.map { it.name!!.asString() }).joinToString()
        val result = job.returnType!!.resolve()
        val unit = result.declaration.qualifiedName?.asString() == "kotlin.Unit"
        if (!unit) twin.returns(result.toTypeName().copy(nullable = true))
        val guard = if (job.annotations.any { it.annotationType.resolve().declaration.qualifiedName?.asString() == RESTORING }) {
            ", selfManagedWorld"
        } else ""
        val gone = if (unit) "return" else "return null"
        val go = if (unit) "" else "return "
        twin.addStatement("val world = %M(at.world) ?: $gone", WORLD_OF)
            .beginControlFlow("${go}%M(schedulers.region(%T.Block(at.world, at.x, at.y, at.z)))", WITH_CONTEXT, HOLDER_ID)
            .beginControlFlow("governor.%M(world, at.x shr 4, at.z shr 4$guard) { throttle ->", THROTTLED_CALL)
            .addStatement("%L(%L)", name, args)
            .endControlFlow()
            .endControlFlow()
        job.containingFile?.let(twin::addOriginatingKSFile)
        FileSpec.builder(job.packageName.asString(), "${name.replaceFirstChar(Char::uppercase)}Throttled")
            .indent("    ")
            .addFunction(twin.build())
            .build()
            .writeTo(codeGenerator, aggregating = false)
    }
}
