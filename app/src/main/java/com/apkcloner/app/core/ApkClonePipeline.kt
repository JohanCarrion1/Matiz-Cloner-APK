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
        val label: String,
        val adaptedStrings: Int = 0
    )

    fun clone(
        sourceApks: List<File>,
        originalPackage: String,
        suffix: String,
        originalLabel: String,
        cloneLabel: String = originalLabel + ManifestPatcher.LABEL_SUFFIX,
        adaptCode: Boolean = true,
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
            val identifiers = ManifestPatcher.patch(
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

            var adaptedStrings = 0
            val compatible = File(workDir, "compatible.apk")
            val toAlign = if (adaptCode) {
                progress("Adaptando compatibilidad…")
                adaptedStrings = DexCompatPatcher(identifiers).patch(unsigned, compatible, File(workDir, "dex-work")).changedStrings
                compatible
            } else unsigned
            progress("Alineando…")
            val aligned = File(workDir, "aligned.apk")
            ZipAligner().align(toAlign, aligned)

            progress("Firmando…")
            val signed = File(workDir, "clon.apk")
            if (signed.exists()) signed.delete()
            signer.sign(aligned, signed)
            if (!signed.exists() || signed.length() == 0L) {
                throw CloneException("La firma del APK falló")
            }

            progress("Verificando APK y firma…")
            val verification = com.android.apksig.ApkVerifier.Builder(signed).build().verify()
            if (!verification.isVerified) throw CloneException("El APK generado no superó la verificación de firma: ${verification.errors}")
            val result = Result(signed, newPackage, newLabel, adaptedStrings)
            inputDir.deleteRecursively()
            unsigned.delete()
            compatible.delete()
            aligned.delete()
            return result
        } catch (e: java.util.concurrent.CancellationException) {
            throw e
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
