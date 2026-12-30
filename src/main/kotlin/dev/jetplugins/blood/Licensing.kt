package dev.jetplugins.blood

import com.google.gson.JsonParser
import com.intellij.ide.plugins.cl.PluginAwareClassLoader
import com.intellij.ui.LicensingFacade
import java.security.MessageDigest
import java.security.Signature
import java.security.cert.*
import java.util.Base64

/**
 * Supplement the IDE's paid plugin enforcement at run and refactoring boundaries. Protocol and
 * public roots: JetBrains Marketplace CheckLicense, platform 243+. The IDE selects the entitlement
 * for this product and release (including trials).
 */
internal object Licensing {
    private val cache = LicenseCache()

    fun problem(): String? {
        val descriptor = (javaClass.classLoader as? PluginAwareClassLoader)?.pluginDescriptor
        if (descriptor?.pluginId?.idString != "dev.jetplugins.blood")
            return "Blood Pro is unavailable"
        // Only the local development and UI fixture archives omit the paid descriptor.
        val product = descriptor.productCode ?: return null
        val facade =
            LicensingFacade.getInstance()
                ?: return "IntelliJ is still loading licenses. Try again in a moment."
        val stamp = facade.getConfirmationStamp(product)
        if (stamp != null && cache.valid(product, stamp)) return null
        return "Activate Blood Pro in Help → Manage Licenses, then try again."
    }
}

/** Never persist a stamp. Invalidate immediately on an account or ticket change. */
internal class LicenseCache(
    private val verifier: (String, Long) -> Boolean = MarketplaceStamp::verify
) {
    private var last: ByteArray? = null
    private var checked = 0L
    private var expiresAt = 0L

    @Synchronized
    fun valid(product: String, stamp: String, now: Long = System.currentTimeMillis()): Boolean {
        if (stamp.length !in 1..262144) return false
        val fingerprint =
            MessageDigest.getInstance("SHA-256").digest((product + "\u0000" + stamp).toByteArray())
        if (now in checked until expiresAt && fingerprint.contentEquals(last)) return true
        last = null
        if (!verifier(stamp, now)) return false
        checked = now
        expiresAt =
            if (stamp.startsWith("stamp:")) {
                val issued =
                    stamp.split(':', limit = 4).getOrNull(2)?.toLongOrNull() ?: return false
                minOf(now + 300000, issued + 3600000)
            } else now + 14400000
        last = fingerprint
        return true
    }
}

internal object MarketplaceStamp {
    val roots by lazy {
        requireNotNull(javaClass.getResourceAsStream("/jetbrains-licensing.pem")).use { stream ->
            CertificateFactory.getInstance("X.509")
                .generateCertificates(stream)
                .map { TrustAnchor(it as X509Certificate, null) }
                .toSet()
        }
    }

    private fun decode(encoded: String) = Base64.getDecoder().decode(encoded)

    private fun signer(chain: List<String>, fallback: Boolean): X509Certificate {
        val factory = CertificateFactory.getInstance("X.509")
        val certificates = chain.map {
            factory.generateCertificate(decode(it).inputStream()) as X509Certificate
        }
        val leaf = certificates.first()
        val params = PKIXBuilderParameters(roots, X509CertSelector().apply { certificate = leaf })
        // Marketplace activation codes can remain valid as perpetual fallback licenses.
        if (fallback) params.date = leaf.notBefore
        params.isRevocationEnabled = false
        params.addCertStore(
            CertStore.getInstance("Collection", CollectionCertStoreParameters(certificates))
        )
        val path = CertPathBuilder.getInstance("PKIX").build(params).certPath
        require(path.certificates.isNotEmpty())
        CertPathValidator.getInstance("PKIX").validate(path, params)
        return leaf
    }

    fun verify(stamp: String, now: Long): Boolean {
        return try {
            when (stamp.substringBefore(':')) {
                "key" -> {
                    val fields = stamp.removePrefix("key:").split('-', limit = 5)
                    if (fields.size != 4 || fields.first().isBlank()) return false
                    val (id, data, signature, certificate) = fields
                    val bytes = decode(data)
                    val check = Signature.getInstance("SHA1withRSA")
                    check.initVerify(signer(listOf(certificate), true))
                    check.update(bytes)
                    check.verify(decode(signature)) &&
                        JsonParser.parseString(bytes.toString(Charsets.UTF_8))
                            .asJsonObject
                            .get("licenseId")
                            ?.asString == id
                }
                "stamp" -> {
                    val fields = stamp.removePrefix("stamp:").split(':', limit = 17)
                    if (fields.size !in 6..16 || fields[0].isBlank() || fields[0] != fields[2])
                        return false
                    val issued = fields[1].toLong()
                    if (issued <= now - 3600000 || issued >= now + 3600000) return false
                    val check = Signature.getInstance(fields[3])
                    check.initVerify(signer(fields.drop(5), false))
                    check.update(("$issued:" + fields[2]).toByteArray())
                    check.verify(decode(fields[4]))
                }
                else -> false
            }
        } catch (_: java.security.GeneralSecurityException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        } catch (_: IllegalStateException) {
            false
        } catch (_: com.google.gson.JsonParseException) {
            false
        }
    }
}
