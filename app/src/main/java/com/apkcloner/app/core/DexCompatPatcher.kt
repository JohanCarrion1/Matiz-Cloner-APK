package com.apkcloner.app.core

import org.jf.dexlib2.DexFileFactory
import org.jf.dexlib2.Opcode
import org.jf.dexlib2.Opcodes
import org.jf.dexlib2.iface.instruction.Instruction
import org.jf.dexlib2.iface.instruction.OneRegisterInstruction
import org.jf.dexlib2.iface.instruction.ReferenceInstruction
import org.jf.dexlib2.iface.reference.StringReference
import org.jf.dexlib2.iface.value.EncodedValue
import org.jf.dexlib2.iface.value.StringEncodedValue
import org.jf.dexlib2.immutable.instruction.ImmutableInstruction21c
import org.jf.dexlib2.immutable.instruction.ImmutableInstruction31c
import org.jf.dexlib2.immutable.reference.ImmutableStringReference
import org.jf.dexlib2.immutable.value.ImmutableStringEncodedValue
import org.jf.dexlib2.rewriter.*
import org.jf.dexlib2.writer.pool.DexPool
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Rewrites known identifiers only. Class/type/method names and unrelated strings stay intact. */
class DexCompatPatcher(private val identifiers: Map<String, String>) {
    data class Summary(val dexFiles: Int, val changedStrings: Int)

    fun rewriteString(value: String): String {
        identifiers[value]?.let { return it }
        if (value.startsWith("content://")) {
            val end = value.indexOfAny(charArrayOf('/', '?', '#'), 10).let { if (it < 0) value.length else it }
            val authority = value.substring(10, end)
            identifiers[authority]?.let { return "content://$it${value.substring(end)}" }
        }
        return value
    }

    fun patch(input: File, output: File, work: File): Summary {
        work.mkdirs()
        var dexCount = 0
        var changes = 0
        val source = File(work, "source.dex")
        val target = File(work, "patched.dex")
        try {
            ZipFile(input).use { zip ->
                ZipOutputStream(output.outputStream().buffered()).use { out ->
                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        var replacement: File? = null
                        if (entry.name.matches(Regex("classes(?:[0-9]+)?\\.dex"))) {
                            dexCount++
                            zip.getInputStream(entry).use { src -> source.outputStream().use { src.copyTo(it, 64 * 1024) } }
                            changes += patchDex(source, target).also { if (it > 0) replacement = target }
                        }
                        val next = ZipEntry(entry.name).apply {
                            time = entry.time
                            method = if (replacement != null) ZipEntry.DEFLATED else entry.method
                            if (method == ZipEntry.STORED) { size = entry.size; crc = entry.crc }
                        }
                        out.putNextEntry(next)
                        if (!entry.isDirectory) {
                            (replacement?.inputStream() ?: zip.getInputStream(entry)).use { it.copyTo(out, 64 * 1024) }
                        }
                        out.closeEntry()
                        source.delete()
                        target.delete()
                    }
                }
            }
            return Summary(dexCount, changes)
        } catch (e: Exception) {
            output.delete()
            throw CloneException("No se pudieron adaptar las referencias internas. Reintenta desactivando Compatibilidad avanzada. ${e.message}", e)
        } finally { source.delete(); target.delete(); work.deleteRecursively() }
    }

    private fun patchDex(input: File, output: File): Int {
        val dex = DexFileFactory.loadDexFile(input, Opcodes.getDefault())
        val count = dex.stringReferences.count { rewriteString(it.string) != it.string }
        if (count == 0) return 0
        val module = object : RewriterModule() {
            override fun getInstructionRewriter(rewriters: Rewriters): Rewriter<Instruction> {
                val normal = super.getInstructionRewriter(rewriters)
                return Rewriter { instruction ->
                    val opcode = instruction.opcode
                    val reference = (instruction as? ReferenceInstruction)?.reference as? StringReference
                    val value = reference?.string
                    val replacement = value?.let { rewriteString(it) }
                    if (replacement != null && replacement != value) {
                        val register = (instruction as OneRegisterInstruction).registerA
                        when (opcode) {
                            Opcode.CONST_STRING -> ImmutableInstruction21c(Opcode.CONST_STRING, register, ImmutableStringReference(replacement))
                            Opcode.CONST_STRING_JUMBO -> ImmutableInstruction31c(Opcode.CONST_STRING_JUMBO, register, ImmutableStringReference(replacement))
                            else -> normal.rewrite(instruction)
                        }
                    } else normal.rewrite(instruction)
                }
            }
            override fun getEncodedValueRewriter(rewriters: Rewriters): Rewriter<EncodedValue> {
                val normal = super.getEncodedValueRewriter(rewriters)
                return Rewriter { value ->
                    if (value is StringEncodedValue) ImmutableStringEncodedValue(rewriteString(value.value))
                    else normal.rewrite(value)
                }
            }
        }
        DexPool.writeTo(output.path, DexRewriter(module).dexFileRewriter.rewrite(dex))
        // Reparse the result to reject truncated or unsupported output before signing it.
        DexFileFactory.loadDexFile(output, Opcodes.getDefault()).classes.size
        return count
    }
}
