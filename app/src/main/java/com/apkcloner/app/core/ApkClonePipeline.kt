package com.apkcloner.app.core

import com.reandroid.apk.ApkBundle
import com.reandroid.apk.ApkModule
import java.io.File

class ClonePipeline(
    private val workDir: File,
    private val signer: CloneSigner
) {

    data class Result(
        val apkFile: File,
        val packageName: String,
        val label: String
    )

    fun clone(
        sourceApks: List<File>,
        originalPackage: String,
        suffix: String,
        originalLabel: String,
        progress: (String) -> Unit
    ): Result {
        require(sourceApks.isNotEmpty()) { "No hay APKs de origen" }
        require(suffix.matches(SUFFIX_REGEX)) {
            "Sufijo inválido: debe empezar con '.' y usar solo letras, dígitos o '_'"
        }
        val newPackage = originalPackage + suffix
        val newLabel = originalLabel + ManifestPatcher.LABEL_SUFFIX

        val inputDir = File(workDir, "input")
        if (inputDir.exists()) inputDir.deleteRecursively()
        inputDir.mkdirs()
        val staged = sourceApks.map { src ->
            src.copyTo(File(inputDir, src.name), overwrite = true)
        }

        progress("Cargando APK(s)…")
        val bundle = ApkBundle()
        var merged: ApkModule? = null
        try {
            if (staged.size == 1) {
                progress("Cargando APK único…")
                merged = ApkModule()
                merged.loadApk(staged[0])
                merged.apkSignatureBlock = null
            } else {
                progress("Combinando ${staged.size} APKs…")
                bundle.loadApkDirectory(inputDir)
                merged = bundle.mergeModules(false)
                merged.apkSignatureBlock = null
            }

            progress("Modificando manifiesto…")
            val manifest = merged.androidManifest
                ?: throw CloneException("El APK no contiene AndroidManifest.xml")
            val actualOldPackage = manifest.packageName
                ?: throw CloneException("No se pudo leer el paquete original")
            ManifestPatcher.patch(
                manifest,
                if (merged.hasTableBlock()) merged.tableBlock else null,
                actualOldPackage,
                newPackage,
                newLabel
            )
            stripV1Signature(merged)
            merged.refreshTable()
            merged.refreshManifest()

            progress("Escribiendo APK…")
            val unsigned = File(workDir, "unsigned.apk")
            if (unsigned.exists()) unsigned.delete()
            merged.writeApk(unsigned)

            progress("Alineando…")
            val aligned = File(workDir, "aligned.apk")
            ZipAligner().align(unsigned, aligned)

            progress("Firmando…")
            val signed = File(workDir, "clon.apk")
            if (signed.exists()) signed.delete()
            signer.sign(aligned, signed)
            if (!signed.exists() || signed.length() == 0L) {
                throw CloneException("La firma del APK falló")
            }

            val result = Result(signed, newPackage, newLabel)
            inputDir.deleteRecursively()
            unsigned.delete()
            aligned.delete()
            return result
        } catch (e: CloneException) {
            throw e
        } catch (e: Exception) {
            throw CloneException(e.message ?: e.javaClass.simpleName, e)
        } finally {
            try {
                merged?.close()
            } catch (ignored: Exception) {
            }
            try {
                bundle.close()
            } catch (ignored: Exception) {
            }
        }
    }

    private fun stripV1Signature(module: ApkModule) {
        val zipMap = module.zipEntryMap
        zipMap.removeIf(java.util.function.Predicate { source ->
            source != null && ZipAligner.isSignatureEntry(source.name)
        })
    }

    companion object {
        val SUFFIX_REGEX = Regex("""^\.[A-Za-z][A-Za-z0-9_]*$""")
    }
}
