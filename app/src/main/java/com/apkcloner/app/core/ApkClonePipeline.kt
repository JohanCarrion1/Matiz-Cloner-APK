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
        cloneLabel: String = originalLabel + ManifestPatcher.LABEL_SUFFIX,
        progress: (String) -> Unit
    ): Result {
        require(sourceApks.isNotEmpty()) { "No hay APKs de origen" }
        require(suffix.matches(SUFFIX_REGEX)) {
            "Sufijo inválido: debe empezar con '.' y usar solo letras, dígitos o '_'"
        }
        val newPackage = originalPackage + suffix
        val newLabel = cloneLabel.trim()
        require(newLabel.isNotEmpty() && newLabel.length <= 60) { "El nombre debe tener entre 1 y 60 caracteres" }

        val inputDir = File(workDir, "input")
        if (inputDir.exists()) inputDir.deleteRecursively()
        inputDir.mkdirs()
        sourceApks.forEach { src ->
            src.copyTo(File(inputDir, src.name), overwrite = true)
        }

        progress("Cargando APK(s)…")
        val bundle = ApkBundle()
        var merged: ApkModule? = null
        try {
            // Load all APKs into the bundle
            bundle.loadApkDirectory(inputDir)
            merged = bundle.mergeModules(false)
            
            if (merged == null) {
                throw CloneException("No se pudo cargar el APK")
            }
            
            merged.apkSignatureBlock = null

            progress("Modificando manifiesto…")
            val manifest = merged.androidManifest
                ?: throw CloneException("El APK no contiene AndroidManifest.xml")
            val actualOldPackage = manifest.packageName
                ?: throw CloneException("No se pudo leer el paquete original")
            require(actualOldPackage == originalPackage) { "El APK no corresponde a la aplicación seleccionada" }
            ManifestPatcher.patch(
                manifest,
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

            // Resource tables and split modules are no longer needed during alignment/signing.
            merged.close()
            merged = null
            bundle.close()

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
