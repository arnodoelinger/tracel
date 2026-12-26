package com.tracel.platform.common.capture.nbt

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

private const val MAX_DEPTH = 512

private const val END = 0
private const val BYTE = 1
private const val SHORT = 2
private const val INT = 3
private const val LONG = 4
private const val FLOAT = 5
private const val DOUBLE = 6
private const val BYTES = 7
private const val STRING = 8
private const val LIST = 9
private const val COMPOUND = 10
private const val INTS = 11
private const val LONGS = 12

/**
 * A compound: numbers, strings, arrays, [NbtList]s and other compounds by name, in file order.
 */
internal class NbtMap(fields: Map<String, Any>) : Map<String, Any> by fields

/**
 * A list of values of one [type]. An empty one remembers the type it was stored with.
 */
internal class NbtList(items: List<Any>, val type: Int = items.firstOrNull()?.let(::typeOf) ?: END) : List<Any> by items

/**
 * Gzipped `NBT` as plain values, and back.
 */
internal object Nbt {
    /**
     * The compound in [gzipped], or `null` when it is not one.
     */
    fun read(gzipped: ByteArray): NbtMap? = runCatching {
        val plain = GZIPInputStream(gzipped.inputStream()).use { it.readBytes() }
        val input = DataInputStream(plain.inputStream())
        if (input.readByte().toInt() != COMPOUND) return null
        val _ = input.readUTF()
        input.compound(depth = 0).takeIf { input.available() == 0 }
    }.getOrNull()

    fun write(root: Map<String, Any>): ByteArray {
        val plain = ByteArrayOutputStream()
        DataOutputStream(plain).apply {
            writeByte(COMPOUND)
            writeUTF("")
            compound(root)
        }
        val gzipped = ByteArrayOutputStream(plain.size() / 3 + 32)
        GZIPOutputStream(gzipped).use(plain::writeTo)
        return gzipped.toByteArray()
    }

    private fun DataInputStream.compound(depth: Int): NbtMap {
        val fields = LinkedHashMap<String, Any>()
        while (true) {
            val type = readByte().toInt()
            if (type == END) return NbtMap(fields)
            fields[readUTF()] = value(type, depth + 1)
        }
    }

    private fun DataInputStream.value(type: Int, depth: Int): Any {
        check(depth < MAX_DEPTH) { "NBT nested too deep." }
        return when (type) {
            BYTE -> readByte()
            SHORT -> readShort()
            INT -> readInt()
            LONG -> readLong()
            FLOAT -> readFloat()
            DOUBLE -> readDouble()
            BYTES -> ByteArray(count()).also(::readFully)
            STRING -> readUTF()
            LIST -> {
                val element = readByte().toInt()
                NbtList(List(count()) { value(element, depth + 1) }, element)
            }
            COMPOUND -> compound(depth)
            INTS -> IntArray(count()) { readInt() }
            LONGS -> LongArray(count()) { readLong() }
            else -> error("Unknown NBT tag $type.")
        }
    }

    // Every element takes a byte at least, so a broken length cannot ask for gigabytes
    private fun DataInputStream.count(): Int = readInt().also { check(it in 0..available()) { "NBT runs past its end." } }

    private fun DataOutputStream.compound(fields: Map<String, Any>) {
        for ([name, value] in fields) {
            writeByte(typeOf(value))
            writeUTF(name)
            value(value)
        }
        writeByte(END)
    }

    private fun DataOutputStream.value(value: Any) {
        when (value) {
            is Byte -> writeByte(value.toInt())
            is Short -> writeShort(value.toInt())
            is Int -> writeInt(value)
            is Long -> writeLong(value)
            is Float -> writeFloat(value)
            is Double -> writeDouble(value)
            is String -> writeUTF(value)
            is NbtMap -> compound(value)
            is NbtList -> {
                writeByte(value.type)
                writeInt(value.size)
                value.forEach { value(it) }
            }
            is ByteArray -> {
                writeInt(value.size)
                write(value)
            }
            is IntArray -> {
                writeInt(value.size)
                value.forEach(::writeInt)
            }
            is LongArray -> {
                writeInt(value.size)
                value.forEach(::writeLong)
            }
        }
    }
}

private fun typeOf(value: Any): Int = when (value) {
    is Byte -> BYTE
    is Short -> SHORT
    is Int -> INT
    is Long -> LONG
    is Float -> FLOAT
    is Double -> DOUBLE
    is ByteArray -> BYTES
    is String -> STRING
    is NbtList -> LIST
    is NbtMap -> COMPOUND
    is IntArray -> INTS
    is LongArray -> LONGS
    else -> error("${value.javaClass.name} is not NBT.")
}
