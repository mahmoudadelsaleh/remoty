package com.mahmoudadel.masbrowser.phone

import android.content.Context
import android.provider.Settings
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec

/** Base32 (RFC 4648) without padding — same as the SatLive activator. */
object Base32 {
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

    fun encode(bytes: ByteArray): String {
        val builder = StringBuilder()
        var buffer = 0
        var bits = 0
        for (value in bytes) {
            buffer = (buffer shl 8) or (value.toInt() and 0xFF)
            bits += 8
            while (bits >= 5) {
                builder.append(ALPHABET[(buffer shr (bits - 5)) and 31])
                bits -= 5
            }
        }
        if (bits > 0) builder.append(ALPHABET[(buffer shl (5 - bits)) and 31])
        return builder.toString()
    }

    fun decode(text: String): ByteArray? {
        val out = ByteArrayOutputStream()
        var buffer = 0
        var bits = 0
        for (ch in text) {
            val value = ALPHABET.indexOf(ch)
            if (value < 0) return null
            buffer = (buffer shl 5) or value
            bits += 5
            if (bits >= 8) {
                out.write((buffer shr (bits - 8)) and 0xFF)
                bits -= 8
            }
        }
        return out.toByteArray()
    }
}

/** What an entry point asks about activation. */
interface Entitlement {
    data class Verdict(val licensed: Boolean, val detail: String)

    fun check(context: Context): Verdict
}

/**
 * One place to swap the check. Today it always answers "licensed": activation is not
 * enforced, the signed-code verifier below is wired but never consulted.
 */
object LicenseHooks {
    val entitlement: Entitlement = AlwaysLicensedEntitlement
}

object AlwaysLicensedEntitlement : Entitlement {
    override fun check(context: Context): Entitlement.Verdict = Entitlement.Verdict(true, "licensed")
}

/**
 * The later path: a code issued by his activator. Same ECDSA P-256 signature over the
 * payload, same 15-byte payload plus 64-byte signature (79 bytes, base32) and the same
 * device code as License.kt in the Sat-live repo, so one activator can serve both apps.
 * Only the public key is here; the private key never leaves his activator.
 */
object SignedCodesEntitlement : Entitlement {
    override fun check(context: Context): Entitlement.Verdict {
        val stored = context.getSharedPreferences("lic", Context.MODE_PRIVATE).getString("code", null)
            ?: return Entitlement.Verdict(false, "مفيش كود تفعيل")
        val parsed = License.parse(context, stored)
        return if (parsed.first != null) {
            Entitlement.Verdict(true, "code")
        } else {
            Entitlement.Verdict(false, parsed.second ?: "كود تفعيل غير صالح")
        }
    }
}

object License {
    private const val PUBLIC_KEY_B64 = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE4+DBhoo877/O5gWqaPBVIwVCLo+vHlCefuRKlOKW2ofuy+frt7JUSCwPmSo+VsR8szpkG5k/vQ07QuAjdyasMA=="
    private const val DEVICE_SALT = "satlivemas|v1|"

    class Parsed(val plan: Int, val viewing: Boolean, val issued: Int, val days: Int)

    fun deviceId(context: Context): ByteArray {
        val androidId = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: "0"
        val hash = MessageDigest.getInstance("SHA-256").digest((DEVICE_SALT + androidId).toByteArray())
        return hash.copyOf(8)
    }

    /** The 13 base32 characters shown to him, grouped like SatLive shows them. */
    fun deviceCode(context: Context): String = Base32.encode(deviceId(context)).chunked(4).joinToString("-")

    fun parse(context: Context, codeRaw: String): Pair<Parsed?, String?> {
        val clean = Digits.latin(codeRaw).uppercase(java.util.Locale.US).filter { it in 'A'..'Z' || it in '2'..'7' }
        val raw = Base32.decode(clean) ?: return Pair(null, "الكود فيه رموز غير صالحة")
        if (raw.size != 79) return Pair(null, "طول الكود غير صحيح، انسخه كامل")
        val payload = raw.copyOfRange(0, 15)
        if (!verify(payload, raw.copyOfRange(15, 79))) return Pair(null, "كود تفعيل غير صالح")
        if (payload[0].toInt() != 1) return Pair(null, "إصدار الكود غير مدعوم")
        if (!payload.copyOfRange(7, 15).contentEquals(deviceId(context))) return Pair(null, "الكود ده لجهاز تاني")
        val plan = payload[1].toInt() and 0xFF
        val viewing = (payload[2].toInt() and 1) == 1
        val issued = ((payload[3].toInt() and 0xFF) shl 8) or (payload[4].toInt() and 0xFF)
        val days = ((payload[5].toInt() and 0xFF) shl 8) or (payload[6].toInt() and 0xFF)
        return Pair(Parsed(plan, viewing, issued, days), null)
    }

    private fun verify(payload: ByteArray, signatureRaw: ByteArray): Boolean = try {
        val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64.decode(PUBLIC_KEY_B64, Base64.NO_WRAP)))
        val verifier = Signature.getInstance("SHA256withECDSA")
        verifier.initVerify(key)
        verifier.update(payload)
        verifier.verify(rawToDer(signatureRaw))
    } catch (t: Throwable) {
        false
    }

    private fun rawToDer(raw: ByteArray): ByteArray {
        fun encode(x: ByteArray): ByteArray {
            var i = 0
            while (i < x.size - 1 && x[i].toInt() == 0) i++
            var value = x.copyOfRange(i, x.size)
            if ((value[0].toInt() and 0x80) != 0) value = byteArrayOf(0) + value
            return byteArrayOf(0x02, value.size.toByte()) + value
        }
        val body = encode(raw.copyOfRange(0, 32)) + encode(raw.copyOfRange(32, 64))
        return byteArrayOf(0x30, body.size.toByte()) + body
    }
}
