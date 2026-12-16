package dev.omalauncher.linux

import dev.omalauncher.widgets.lang.hex
import org.bouncycastle.bcpg.HashAlgorithmTags
import org.bouncycastle.openpgp.PGPPublicKeyRing
import org.bouncycastle.openpgp.PGPSignature
import org.bouncycastle.openpgp.PGPSignatureList
import org.bouncycastle.openpgp.bc.BcPGPObjectFactory
import org.bouncycastle.openpgp.operator.bc.BcKeyFingerprintCalculator
import org.bouncycastle.openpgp.operator.bc.BcPGPContentVerifierBuilderProvider
import java.io.InputStream

internal fun verifyRootfs(
    keyRing: InputStream,
    signature: ByteArray,
    archive: InputStream,
    checkCancelled: () -> Unit,
): Boolean {
    val key = PGPPublicKeyRing(keyRing, BcKeyFingerprintCalculator()).publicKey
    if (!key.fingerprint.hex().equals("68B3537F39A313B3E574D06777193F152BDBE6A6", true)) return false
    val signatures = BcPGPObjectFactory(signature).nextObject() as? PGPSignatureList ?: return false
    if (signatures.size() != 1) return false
    val signed = signatures[0]
    if (signed.keyID != key.keyID || signed.signatureType != PGPSignature.BINARY_DOCUMENT) return false
    if (signed.hashAlgorithm !in listOf(HashAlgorithmTags.SHA256, HashAlgorithmTags.SHA384, HashAlgorithmTags.SHA512)) return false
    signed.init(BcPGPContentVerifierBuilderProvider(), key)
    val chunk = ByteArray(128 * 1024)
    while (true) {
        checkCancelled()
        val n = archive.read(chunk)
        if (n < 0) break
        signed.update(chunk, 0, n)
    }
    return signed.verify()
}
