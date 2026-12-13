package com.nuvio.tv.core.runtime

import android.os.Build
import android.system.Os
import android.system.OsConstants
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import org.conscrypt.Conscrypt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Full flavor only: checks the bundled native provider without changing global providers. */
@RunWith(AndroidJUnit4::class)
class ConscryptNativeCompatibilityTest {
    @Test
    fun explicitProviderLoadsNativeCodeAndRetainsRequiredApis() {
        val context = explicitContext()
        assertTrue(Conscrypt.isConscrypt(context.socketFactory))
        (context.socketFactory.createSocket() as SSLSocket).use { socket ->
            assertTrue(Conscrypt.isConscrypt(socket))
            Conscrypt.setUseSessionTickets(socket, true)
            Conscrypt.setApplicationProtocols(socket, arrayOf("http/1.1"))
        }
        val digest = MessageDigest.getInstance("SHA-256", context.provider)
        assertTrue(Conscrypt.isConscrypt(digest.provider))
        assertEquals(32, digest.digest(byteArrayOf(1, 2, 3)).size)
    }

    /** Opt in with -e conscryptTlsSmoke true; only the fixed public Maven host is contacted. */
    @Test(timeout = 30_000)
    fun explicitProviderCompletesAuthenticatedTlsHandshake() {
        assumeTrue("Public TLS smoke requires explicit opt-in",
            InstrumentationRegistry.getArguments().getString("conscryptTlsSmoke") == "true")
        val context = explicitContext()
        Socket().use { transport ->
            transport.connect(InetSocketAddress("repo.maven.apache.org", 443), 10_000)
            (context.socketFactory.createSocket(transport, "repo.maven.apache.org", 443, true) as SSLSocket).use { socket ->
                socket.soTimeout = 10_000
                assertTrue(Conscrypt.isConscrypt(socket))
                socket.sslParameters = socket.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
                Conscrypt.setUseSessionTickets(socket, true)
                Conscrypt.setApplicationProtocols(socket, arrayOf("http/1.1"))
                socket.startHandshake()
                assertTrue(socket.session.protocol in setOf("TLSv1.2", "TLSv1.3"))
                assertTrue(socket.session.peerCertificates.isNotEmpty())
                assertEquals("http/1.1", Conscrypt.getApplicationProtocol(socket))
                assertTrue(Conscrypt.isConscrypt(context.provider))
            }
        }
    }

    private fun explicitContext(): SSLContext {
        Conscrypt.checkAvailability()
        assertTrue(Conscrypt.isAvailable())
        val version = Conscrypt.version()
        assertEquals("2.6.3", "${version.major()}.${version.minor()}.${version.patch()}")
        val provider = Conscrypt.newProvider()
        assertTrue(Conscrypt.isConscrypt(provider))
        Log.i("ConscryptNativeSmoke",
            "provider=2.6.3 pageSize=${Os.sysconf(OsConstants._SC_PAGESIZE)} abis=${Build.SUPPORTED_ABIS.joinToString()}")
        return SSLContext.getInstance("TLS", provider).apply { init(null, null, null) }
    }
}
