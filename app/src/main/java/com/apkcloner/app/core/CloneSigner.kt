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
        val keyStore = KeyStore.getInstance("PKCS12").apply {
            load(ByteArrayInputStream(keystoreBytes), storePass)
        }
        val privateKey = keyStore.getKey(alias, keyPass) as java.security.PrivateKey
        val certificate = keyStore.getCertificate(alias) as java.security.cert.X509Certificate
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
    }
}
