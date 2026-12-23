package com.sarada.tvremote.direct

import android.content.Context
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/** Generates and persists a client RSA-2048 X.509 certificate for Android TV Remote v2 TLS. */
class DirectCertStore(context: Context) {
    private val ksFile = File(context.filesDir, "direct_tv_client.p12")
    private val password = "atvremote".toCharArray()
    private val alias = "atvremote"

    data class ClientIdentity(
        val keyStore: KeyStore,
        val certificate: X509Certificate,
        val privateKey: PrivateKey,
    )

    fun getOrCreateIdentity(): ClientIdentity {
        val ks = KeyStore.getInstance("PKCS12")
        if (ksFile.exists()) {
            ksFile.inputStream().use { ks.load(it, password) }
            val cert = ks.getCertificate(alias) as? X509Certificate
            val key = ks.getKey(alias, password) as? PrivateKey
            if (cert != null && key != null) {
                return ClientIdentity(ks, cert, key)
            }
        }

        val gen = KeyPairGenerator.getInstance("RSA")
        gen.initialize(2048, SecureRandom())
        val pair = gen.generateKeyPair()
        val cert = createSelfSignedX509(pair, "CN=TVRemotePhone")

        ks.load(null, password)
        ks.setKeyEntry(alias, pair.private, password, arrayOf(cert))
        ksFile.outputStream().use { ks.store(it, password) }
        return ClientIdentity(ks, cert, pair.private)
    }

    fun createSslContext(identity: ClientIdentity): SSLContext {
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        kmf.init(identity.keyStore, password)
        val trustAll = arrayOf<TrustManager>(
            object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
        )
        return SSLContext.getInstance("TLS").apply {
            init(kmf.keyManagers, trustAll, SecureRandom())
        }
    }

    companion object {
        fun unsignedBigEndian(value: BigInteger): ByteArray {
            val raw = value.toByteArray()
            return if (raw.size > 1 && raw[0] == 0.toByte()) {
                raw.copyOfRange(1, raw.size)
            } else {
                raw
            }
        }

        fun modulusAndExponent(cert: X509Certificate): Pair<ByteArray, ByteArray> {
            val rsa = cert.publicKey as RSAPublicKey
            return unsignedBigEndian(rsa.modulus) to unsignedBigEndian(rsa.publicExponent)
        }
    }
}

private fun createSelfSignedX509(pair: KeyPair, cn: String): X509Certificate {
    val now = System.currentTimeMillis()
    val notBefore = Date(now - 24L * 3600_000L)
    val notAfter = Date(now + 10L * 365L * 24L * 3600_000L)

    val serial = BigInteger(63, SecureRandom()).abs().add(BigInteger.ONE)

    // OID 1.2.840.113549.1.1.11 = sha256WithRSAEncryption
    val sigAlgId = derSeq(
        derOid(byteArrayOf(0x2a, 0x86.toByte(), 0x48, 0x86.toByte(), 0xf7.toByte(), 0x0d, 0x01, 0x01, 0x0b)),
        derNull(),
    )

    // CN=<name> (OID 2.5.4.3)
    val cnName = cn.removePrefix("CN=")
    val rdn = derSet(
        derSeq(
            derOid(byteArrayOf(0x55, 0x04, 0x03)),
            derUtf8(cnName),
        )
    )
    val name = derSeq(rdn)

    val validity = derSeq(derUtcTime(notBefore), derUtcTime(notAfter))
    val spki = pair.public.encoded // Already a valid DER SubjectPublicKeyInfo

    val tbs = derSeq(
        derExplicitTag(0, derInteger(BigInteger.valueOf(2))), // v3
        derInteger(serial),
        sigAlgId,
        name,
        validity,
        name,
        spki,
    )

    val sig = Signature.getInstance("SHA256withRSA").apply {
        initSign(pair.private)
        update(tbs)
    }.sign()

    val certDer = derSeq(tbs, sigAlgId, derBitString(sig))
    val cf = CertificateFactory.getInstance("X.509")
    return cf.generateCertificate(ByteArrayInputStream(certDer)) as X509Certificate
}

private fun derTag(tag: Int, body: ByteArray): ByteArray {
    val out = ByteArrayOutputStream()
    out.write(tag)
    val len = body.size
    when {
        len < 128 -> out.write(len)
        len < 256 -> {
            out.write(0x81)
            out.write(len)
        }
        else -> {
            out.write(0x82)
            out.write((len ushr 8) and 0xFF)
            out.write(len and 0xFF)
        }
    }
    out.write(body)
    return out.toByteArray()
}

private fun derSeq(vararg items: ByteArray): ByteArray {
    val out = ByteArrayOutputStream()
    for (item in items) out.write(item)
    return derTag(0x30, out.toByteArray())
}

private fun derSet(vararg items: ByteArray): ByteArray {
    val out = ByteArrayOutputStream()
    for (item in items) out.write(item)
    return derTag(0x31, out.toByteArray())
}

private fun derExplicitTag(num: Int, inner: ByteArray): ByteArray = derTag(0xA0 or num, inner)
private fun derInteger(v: BigInteger): ByteArray = derTag(0x02, v.toByteArray())
private fun derOid(oidBytes: ByteArray): ByteArray = derTag(0x06, oidBytes)
private fun derNull(): ByteArray = byteArrayOf(0x05, 0x00)
private fun derUtf8(s: String): ByteArray = derTag(0x0C, s.toByteArray(Charsets.UTF_8))

private fun derBitString(bytes: ByteArray): ByteArray {
    val body = ByteArray(bytes.size + 1)
    body[0] = 0
    System.arraycopy(bytes, 0, body, 1, bytes.size)
    return derTag(0x03, body)
}

private fun derUtcTime(date: Date): ByteArray {
    val fmt = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }
    return derTag(0x17, fmt.format(date).toByteArray(Charsets.US_ASCII))
}
