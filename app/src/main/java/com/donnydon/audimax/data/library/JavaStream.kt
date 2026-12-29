package com.donnydon.audimax.data.library

import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.IOException

/**
 * Reads the format Java's ObjectOutputStream writes, without creating any of the classes named in
 * it: an object becomes a map of its fields, an enum constant becomes its name, and data a class
 * wrote in its own way is skipped. That makes it safe to use on files from other apps.
 */
class JavaStream private constructor(bytes: ByteArray) {
    private class ClassInfo(val name: String, val flags: Int, val fields: List<Pair<Char, String>>) {
        var parent: ClassInfo? = null
    }

    private val input = DataInputStream(ByteArrayInputStream(bytes))

    /** Things written earlier, which the stream refers back to by number. */
    private val seen = ArrayList<Any?>()
    private var depth = 0

    private fun value(): Any? = value(input.readUnsignedByte())

    private fun value(type: Int): Any? {
        if (++depth > MAX_DEPTH) throw IOException("Nested too deeply")
        try {
            return when (type) {
                NULL -> null
                REFERENCE -> seen.getOrElse(input.readInt() - FIRST_HANDLE) { throw IOException("Unknown reference") }
                STRING -> input.readUTF().also { seen.add(it) }
                CLASS_DESC, PROXY_CLASS_DESC -> classInfo(type)
                CLASS -> classInfo().also { seen.add(it) }
                OBJECT -> {
                    val info = classInfo() ?: throw IOException("Object without a class")
                    val fields = HashMap<String, Any?>()
                    seen.add(fields)
                    readFields(info, fields)
                    fields
                }
                ENUM -> {
                    classInfo()
                    val place = seen.size
                    seen.add(null)
                    value().also { seen[place] = it }
                }
                ARRAY -> {
                    val element = classInfo()?.name?.getOrNull(1) ?: throw IOException("Array without a class")
                    val list = ArrayList<Any?>()
                    seen.add(list)
                    // A false length runs into the end of the data, so it can't use up memory.
                    repeat(input.readInt()) { list.add(field(element)) }
                    list
                }
                BLOCK -> skip(input.readUnsignedByte())
                LONG_BLOCK -> skip(input.readInt())
                else -> throw IOException("Unexpected type $type")
            }
        } finally {
            depth--
        }
    }

    private fun skip(count: Int) {
        if (count < 0 || input.skipBytes(count) != count) throw IOException("Cut short")
    }

    private fun classInfo(type: Int = input.readUnsignedByte()): ClassInfo? {
        if (++depth > MAX_DEPTH) throw IOException("Nested too deeply")
        return readClassInfo(type).also { depth-- }
    }

    private fun readClassInfo(type: Int): ClassInfo? = when (type) {
        NULL -> null
        REFERENCE -> value(type) as? ClassInfo ?: throw IOException("Not a class")
        CLASS_DESC -> {
            val name = input.readUTF()
            input.readLong()
            val place = seen.size
            seen.add(null)
            val flags = input.readUnsignedByte()
            val fields = List(input.readUnsignedShort()) {
                val kind = input.readUnsignedByte().toChar()
                val field = input.readUTF()
                if (kind == 'L' || kind == '[') value()
                kind to field
            }
            ClassInfo(name, flags, fields).also {
                seen[place] = it
                skipOwnData()
                it.parent = classInfo()
            }
        }
        PROXY_CLASS_DESC -> {
            val info = ClassInfo("", SERIALIZABLE, emptyList())
            seen.add(info)
            repeat(input.readInt()) { input.readUTF() }
            skipOwnData()
            info.parent = classInfo()
            info
        }
        else -> throw IOException("Not a class")
    }

    private fun readFields(info: ClassInfo, into: HashMap<String, Any?>) {
        for (c in generateSequence(info) { it.parent }.toList().asReversed()) {
            if (c.flags and EXTERNALIZABLE != 0) {
                if (c.flags and BLOCK_DATA == 0) throw IOException("${c.name} can't be read")
                skipOwnData()
                continue
            }
            for ((kind, name) in c.fields) into[name] = field(kind)
            if (c.flags and WRITE_METHOD != 0) skipOwnData()
        }
    }

    private fun skipOwnData() {
        while (true) {
            val type = input.readUnsignedByte()
            if (type == END_OF_DATA) return
            value(type)
        }
    }

    private fun field(kind: Char): Any? = when (kind) {
        'B' -> input.readByte()
        'C' -> input.readChar()
        'D' -> input.readDouble()
        'F' -> input.readFloat()
        'I' -> input.readInt()
        'J' -> input.readLong()
        'S' -> input.readShort()
        'Z' -> input.readBoolean()
        'L', '[' -> value()
        else -> throw IOException("Unknown field type $kind")
    }

    companion object {
        private const val MAX_DEPTH = 100
        private const val FIRST_HANDLE = 0x7e0000

        private const val NULL = 0x70
        private const val REFERENCE = 0x71
        private const val CLASS_DESC = 0x72
        private const val OBJECT = 0x73
        private const val STRING = 0x74
        private const val ARRAY = 0x75
        private const val CLASS = 0x76
        private const val BLOCK = 0x77
        private const val END_OF_DATA = 0x78
        private const val LONG_BLOCK = 0x7a
        private const val PROXY_CLASS_DESC = 0x7d
        private const val ENUM = 0x7e

        private const val WRITE_METHOD = 1
        private const val SERIALIZABLE = 2
        private const val EXTERNALIZABLE = 4
        private const val BLOCK_DATA = 8

        /** The fields of the first object in the stream. Throws IOException if it isn't one. */
        @Suppress("UNCHECKED_CAST")
        fun readObject(bytes: ByteArray): Map<String, Any?> {
            val stream = JavaStream(bytes)
            if (stream.input.readInt() != 0xaced0005.toInt()) throw IOException("Not a Java object stream")
            return stream.value() as? Map<String, Any?> ?: throw IOException("Not an object")
        }
    }
}
