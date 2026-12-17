package com.example.git

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPublicKey

data class GeneratedSshKey(
    val algorithm: String,
    val publicKeyOpenSsh: String,
    val privateKeyPemPath: String,
)

/**
 * Generates real RSA-2048 OpenSSH keypairs locally and persists the private key
 * inside app-private storage so users can register the public key with GitHub/GitLab/Gitea.
 */
object SshKeyGenerator {

    suspend fun generateRsaKeyPair(
        sshDir: File,
        keyId: String,
        label: String,
    ): GeneratedSshKey = withContext(Dispatchers.IO) {
        if (!sshDir.exists()) sshDir.mkdirs()

        val keyGen = KeyPairGenerator.getInstance("RSA")
        keyGen.initialize(2048)
        val pair = keyGen.generateKeyPair()

        val rsaPub = pair.public as RSAPublicKey
        val pubBlob = encodeOpenSshRsaPublicKey(rsaPub)
        val pubB64 = Base64.encodeToString(pubBlob, Base64.NO_WRAP)
        val sanitizedLabel = label.trim().ifEmpty { "gitnconnect" }.replace(" ", "_")
        val publicKeyLine = "ssh-rsa $pubB64 $sanitizedLabel"

        val privB64 = Base64.encodeToString(pair.private.encoded, Base64.DEFAULT)
        val pem = buildString {
            appendLine("-----BEGIN PRIVATE KEY-----")
            append(privB64)
            if (!privB64.endsWith("\n")) appendLine()
            appendLine("-----END PRIVATE KEY-----")
        }

        val privFile = File(sshDir, "${keyId}_id_rsa")
        privFile.writeText(pem)
        val pubFile = File(sshDir, "${keyId}_id_rsa.pub")
        pubFile.writeText(publicKeyLine)

        GeneratedSshKey(
            algorithm = "RSA-2048",
            publicKeyOpenSsh = publicKeyLine,
            privateKeyPemPath = privFile.absolutePath,
        )
    }

    private fun encodeOpenSshRsaPublicKey(key: RSAPublicKey): ByteArray {
        val baos = ByteArrayOutputStream()
        val dos = DataOutputStream(baos)
        writeSshString(dos, "ssh-rsa".toByteArray(Charsets.US_ASCII))
        writeSshString(dos, key.publicExponent.toByteArray())
        writeSshString(dos, key.modulus.toByteArray())
        dos.flush()
        return baos.toByteArray()
    }

    private fun writeSshString(dos: DataOutputStream, bytes: ByteArray) {
        dos.writeInt(bytes.size)
        dos.write(bytes)
    }
}
