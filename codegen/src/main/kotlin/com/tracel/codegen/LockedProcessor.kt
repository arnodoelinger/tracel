package com.tracel.codegen

import com.google.devtools.ksp.getDeclaredProperties
import com.google.devtools.ksp.processing.*
import com.google.devtools.ksp.symbol.*
import com.squareup.kotlinpoet.*
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.ksp.*

private const val LOCKED = "com.tracel.annotations.Locked"
private const val SUFFIX = "Locked"
private const val MUTEX = "kotlinx.coroutines.sync.Mutex"
private const val REENTRANT = "java.util.concurrent.locks.ReentrantLock"

/**
 * Provider.
 */
public class LockedProcessorProvider : SymbolProcessorProvider {
    override fun create(environment: SymbolProcessorEnvironment): SymbolProcessor =
        LockedProcessor(environment.codeGenerator, environment.logger)
}

/**
 * Writes, for each `@Locked` function `somethingLocked`, the twin `something` that calls it
 * under the lock of its class.
 */
public class LockedProcessor(
    private val codeGenerator: CodeGenerator,
    private val logger: KSPLogger,
) : SymbolProcessor {
    override fun process(resolver: Resolver): List<KSAnnotated> {
        for (body in resolver.getSymbolsWithAnnotation(LOCKED).filterIsInstance<KSFunctionDeclaration>()) {
            val locks = (body.parentDeclaration as? KSClassDeclaration)?.getDeclaredProperties().orEmpty()
                .filter { typeOf(it) == MUTEX || typeOf(it) == REENTRANT }.toList()
            val problem = problemWith(body, locks)
            if (problem != null) logger.error("@Locked function \"${body.simpleName.asString()}\" $problem.", body)
            else write(body, locks.single())
        }
        return emptyList()
    }

    private fun typeOf(property: KSPropertyDeclaration) = property.type.resolve().declaration.qualifiedName?.asString()

    private fun problemWith(body: KSFunctionDeclaration, locks: List<KSPropertyDeclaration>): String? {
        val name = body.simpleName.asString()
        val lock = locks.singleOrNull()
        return when {
            body.parentDeclaration !is KSClassDeclaration -> "must be in a class"
            !name.endsWith(SUFFIX) || name == SUFFIX -> "must have a name that ends with $SUFFIX"
            Modifier.INTERNAL !in body.modifiers -> "must be internal"
            body.extensionReceiver != null -> "must not be an extension"
            body.parameters.any { it.hasDefault } -> "must not have default values, the twin cannot see them"
            lock == null -> "needs exactly one lock in its class, found ${locks.size}"
            Modifier.PRIVATE in lock.modifiers -> "needs \"${lock.simpleName.asString()}\" to be internal"
            typeOf(lock) == MUTEX && Modifier.SUSPEND !in body.modifiers -> "must be suspend to wait for a Mutex"
            else -> null
        }
    }

    private fun write(body: KSFunctionDeclaration, lock: KSPropertyDeclaration) {
        val owner = body.parentDeclaration as KSClassDeclaration
        val inner = body.simpleName.asString()
        val name = inner.removeSuffix(SUFFIX)
        val ofClass = owner.typeParameters.toTypeParameterResolver()
        val types = body.typeParameters.toTypeParameterResolver(ofClass)
        val receiver = owner.toClassName().let { type ->
            if (owner.typeParameters.isEmpty()) type
            else type.parameterizedBy(owner.typeParameters.map { TypeVariableName(it.name.asString()) })
        }
        val twin = FunSpec.builder(name)
            .addModifiers(KModifier.INTERNAL)
            .addTypeVariables((owner.typeParameters + body.typeParameters).map { TypeVariableName(it.name.asString()) })
            .receiver(receiver)
            .returns(body.returnType!!.toTypeName(types))
            .addKdoc("[%T.%L] under its lock.", owner.toClassName(), inner)
        if (Modifier.SUSPEND in body.modifiers) twin.addModifiers(KModifier.SUSPEND)
        for (p in body.parameters) twin.addParameter(p.name!!.asString(), p.type.toTypeName(types))
        val withLock = MemberName(if (typeOf(lock) == MUTEX) "kotlinx.coroutines.sync" else "kotlin.concurrent", "withLock", isExtension = true)
        twin.addStatement(
            "return %N.%M·{ %N(%L) }",
            lock.simpleName.asString(),
            withLock,
            inner,
            body.parameters.map { CodeBlock.of("%N", it.name!!.asString()) }.joinToCode(),
        )
        body.containingFile?.let(twin::addOriginatingKSFile)
        FileSpec.builder(owner.packageName.asString(), "${owner.simpleName.asString()}${name.replaceFirstChar(Char::uppercase)}")
            .indent("    ")
            .addFunction(twin.build())
            .build()
            .writeTo(codeGenerator, aggregating = false)
    }
}
