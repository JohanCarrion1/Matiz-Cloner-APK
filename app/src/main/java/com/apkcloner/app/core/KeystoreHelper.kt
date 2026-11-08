package com.apkcloner.app.core

import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.X509v3CertificateBuilder
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.Security
import java.util.Calendar
import java.util.Date

/**
 * Helper class to generate a valid PKCS12 keystore for signing APKs.
 * Uses BouncyCastle to create a self-signed certificate.
 */
object KeystoreHelper {
    
    private const val KEYSTORE_PASS = "cloner123"
    private const val KEY_ALIAS = "cloner"
    private const val KEY_PASS = "cloner123"
    private const val VALIDITY_YEARS = 100
    
    init {
        Security.addProvider(BouncyCastleProvider())
    }
    
    /**
     * Creates a new PKCS12 keystore with a self-signed certificate.
     * @return ByteArray containing the keystore data
     */
    fun createKeystore(): ByteArray {
        try {
            // Generate RSA key pair
            val keyPairGenerator = KeyPairGenerator.getInstance("RSA", BouncyCastleProvider.PROVIDER_NAME)
            keyPairGenerator.initialize(2048)
            val keyPair = keyPairGenerator.generateKeyPair()
            
            // Create certificate
            val issuer = X500Name("CN=APK Cloner, OU=Development, O=APK Cloner, L=Unknown, ST=Unknown, C=US")
            val subject = issuer
            
            val now = Calendar.getInstance()
            val startDate = now.time
            now.add(Calendar.YEAR, VALIDITY_YEARS)
            val endDate = now.time
            
            val certBuilder = JcaX509v3CertificateBuilder(
                issuer,
                BigInteger.valueOf(System.currentTimeMillis()),
                startDate,
                endDate,
                subject,
                keyPair.public
            )
            
            val contentSigner = JcaContentSignerBuilder("SHA256withRSA").build(keyPair.private)
            val certHolder = certBuilder.build(contentSigner)
            val cert = JcaX509CertificateConverter().getCertificate(certHolder)
            
            // Create keystore
            val keyStore = KeyStore.getInstance("PKCS12")
            keyStore.load(null, null)
            keyStore.setKeyEntry(KEY_ALIAS, keyPair.private, KEY_PASS.toCharArray(), arrayOf(cert))
            
            val baos = ByteArrayOutputStream()
            keyStore.store(baos, KEYSTORE_PASS.toCharArray())
            return baos.toByteArray()
        } catch (e: Exception) {
            throw CloneException("Error al generar el keystore: ${e.message}", e)
        }
    }
    
    /**
     * Gets the keystore password
     */
    fun getKeystorePassword(): String = KEYSTORE_PASS
    
    /**
     * Gets the key alias
     */
    fun getKeyAlias(): String = KEY_ALIAS
    
    /**
     * Gets the key password
     */
    fun getKeyPassword(): String = KEY_PASS
}
