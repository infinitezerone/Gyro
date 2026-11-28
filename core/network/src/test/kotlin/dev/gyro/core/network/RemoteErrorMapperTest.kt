package dev.gyro.core.network

import dev.gyro.core.model.RemoteError
import dev.gyro.core.model.RemoteOperationException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException
import org.junit.Assert.assertEquals
import org.junit.Test

class RemoteErrorMapperTest {

    @Test
    fun `maps network and TLS exceptions to typed RemoteError`() {
        assertEquals(RemoteError.Timeout, SocketTimeoutException("read timed out").toRemoteError())
        assertEquals(RemoteError.TlsError, SSLHandshakeException("cert error").toRemoteError())
        assertEquals(RemoteError.NetworkUnreachable, UnknownHostException("nas.local").toRemoteError())
        assertEquals(RemoteError.NetworkUnreachable, ConnectException("refused").toRemoteError())
        assertEquals(
            RemoteError.AuthFailed,
            RemoteOperationException(RemoteError.AuthFailed, "401").toRemoteError(),
        )
        assertEquals(
            RemoteError.NotFound,
            RuntimeException("wrapped", RemoteOperationException(RemoteError.NotFound)).toRemoteError(),
        )
    }
}
