package app.wakepanel

import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.JSch
import com.jcraft.jsch.KeyPair
import com.jcraft.jsch.Session
import java.io.ByteArrayOutputStream

/** Tiny SSH helper (JSch). Call off the main thread. */
object Ssh {

    class Result(val exit: Int, val output: String)

    /** Generate (once) an RSA key pair for this tablet and return the public key line. */
    fun ensureKey(prefs: Prefs): String {
        if (prefs.sshPrivKey.isNotBlank() && prefs.sshPubKey.isNotBlank()) return prefs.sshPubKey
        val kp = KeyPair.genKeyPair(JSch(), KeyPair.RSA, 3072)
        val prv = ByteArrayOutputStream()
        val pub = ByteArrayOutputStream()
        kp.writePrivateKey(prv)
        kp.writePublicKey(pub, "wakepanel")
        kp.dispose()
        prefs.sshPrivKey = prv.toString("UTF-8")
        prefs.sshPubKey = pub.toString("UTF-8").trim()
        return prefs.sshPubKey
    }

    /** Connected SSH session to the PC (key first, then password if one is saved). */
    fun openSession(prefs: Prefs): Session {
        require(prefs.pcIp.isNotBlank()) { "PC IP address is not set" }
        val jsch = JSch()
        if (prefs.sshPrivKey.isNotBlank()) {
            jsch.addIdentity("wakepanel", prefs.sshPrivKey.toByteArray(), null, null)
        }
        val session = jsch.getSession(prefs.sshUser.ifBlank { "deck" }, prefs.pcIp, prefs.sshPortInt)
        session.setConfig("StrictHostKeyChecking", "no")
        session.setConfig("PreferredAuthentications", "publickey,password")
        if (prefs.sshPassword.isNotEmpty()) session.setPassword(prefs.sshPassword)
        session.setServerAliveInterval(15_000)
        session.connect(6000)
        return session
    }

    fun exec(prefs: Prefs, command: String, timeoutMs: Long = 8000): Result {
        val session = openSession(prefs)
        try {
            val ch = session.openChannel("exec") as ChannelExec
            val out = ByteArrayOutputStream()
            ch.setCommand(command)
            ch.setOutputStream(out)
            ch.setErrStream(out)
            ch.connect(5000)
            val deadline = System.currentTimeMillis() + timeoutMs
            while (!ch.isClosed && System.currentTimeMillis() < deadline) Thread.sleep(100)
            val code = if (ch.isClosed) ch.exitStatus else -1
            ch.disconnect()
            return Result(code, out.toString("UTF-8").trim())
        } finally {
            session.disconnect()
        }
    }

    fun installKeyCommand(pub: String): String {
        val k = pub.replace("'", "")
        return "mkdir -p ~/.ssh && chmod 700 ~/.ssh && touch ~/.ssh/authorized_keys && " +
            "chmod 600 ~/.ssh/authorized_keys && " +
            "(grep -qxF '$k' ~/.ssh/authorized_keys || echo '$k' >> ~/.ssh/authorized_keys) && " +
            "echo KEY_INSTALLED"
    }

    const val CHECK_SLEEP_COMMAND =
        "sudo -n -l /usr/bin/systemctl suspend >/dev/null 2>&1 && echo SLEEP_OK || echo SLEEP_NOPERM"
}
