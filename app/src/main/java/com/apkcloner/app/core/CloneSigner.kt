package com.apkcloner.app.core

import com.android.apksig.ApkSigner
import java.io.ByteArrayInputStream
import java.io.File
import java.security.KeyStore

class CloneSigner(
    keystoreBytes: ByteArray,
    storePass: CharArray,
    private val alias: String,
    private val keyPass: CharArray
) {
    private val keystoreBytes = keystoreBytes.copyOf()
    private val storePass = storePass.copyOf()

    fun sign(input: File, output: File) {
        val keyStore = try {
            KeyStore.getInstance("PKCS12").apply {
                load(ByteArrayInputStream(keystoreBytes), storePass)
            }
        } catch (e: Exception) {
            throw CloneException("Error al cargar el keystore: formato inválido o contraseña incorrecta. Detalles: ${e.message}")
        }
        
        if (!keyStore.containsAlias(alias)) {
            throw CloneException("El alias '$alias' no existe en el keystore. Aliases disponibles: ${keyStore.aliases().toList()}")
        }
        
        val privateKey = try {
            keyStore.getKey(alias, keyPass) as? java.security.PrivateKey
        } catch (e: Exception) {
            throw CloneException("Error al obtener la clave privada del alias '$alias': contraseña incorrecta. Detalles: ${e.message}")
        } ?: throw CloneException("No se pudo obtener la clave privada del alias '$alias'")
        
        val certificate = try {
            keyStore.getCertificate(alias) as? java.security.cert.X509Certificate
        } catch (e: Exception) {
            throw CloneException("Error al obtener el certificado del alias '$alias'. Detalles: ${e.message}")
        } ?: throw CloneException("No se pudo obtener el certificado del alias '$alias'")
        
        try {
            val config = ApkSigner.SignerConfig.Builder("apkcloner", privateKey, listOf(certificate))
                .build()
            ApkSigner.Builder(listOf(config))
                .setV1SigningEnabled(true)
                .setV2SigningEnabled(true)
                .setV3SigningEnabled(true)
                .setAlignmentPreserved(true)
                .setLibraryPageAlignmentBytes(16384)
                .setInputApk(input)
                .setOutputApk(output)
                .setCreatedBy("APK Cloner")
                .build()
                .sign()
        } catch (e: Exception) {
            throw CloneException("Error al firmar el APK: ${e.message}", e)
        }
    }
}
