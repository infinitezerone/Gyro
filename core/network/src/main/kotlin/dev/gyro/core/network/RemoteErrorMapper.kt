package dev.gyro.core.network

import com.hierynomus.mssmb2.SMBApiException
import com.hierynomus.protocol.transport.TransportException
import dev.gyro.core.model.RemoteError
import dev.gyro.core.model.RemoteOperationException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateException
import javax.net.ssl.SSLException

/** Normalizes low-level network/SMB/WebDAV exceptions into a semantic [RemoteError]. */
fun Throwable.toRemoteError(): RemoteError {
    if (this is RemoteOperationException) return error

    val chain = generateSequence(this) { it.cause }.toList()
    for (cause in chain) {
        when (cause) {
            is RemoteOperationException -> return cause.error
            is SocketTimeoutException -> return RemoteError.Timeout
            is SSLException,
            is CertPathValidatorException,
            is CertificateException -> return RemoteError.TlsError
            is UnknownHostException,
            is ConnectException,
            is NoRouteToHostException,
            is TransportException -> return RemoteError.NetworkUnreachable
            is SMBApiException -> return cause.mapSmbStatusToError()
            is IllegalArgumentException -> return RemoteError.InvalidConfig(cause.message)
        }
    }

    val msg = message.orEmpty()
    return when {
        msg.contains("401") || msg.contains("403") -> RemoteError.AuthFailed
        msg.contains("404") -> RemoteError.NotFound
        msg.contains("timeout", ignoreCase = true) -> RemoteError.Timeout
        else -> RemoteError.Unknown(message ?: javaClass.simpleName)
    }
}

private fun SMBApiException.mapSmbStatusToError(): RemoteError {
    val statusName = status?.name.orEmpty()
    return when {
        statusName.contains("LOGON_FAILURE") ||
            statusName.contains("ACCESS_DENIED") ||
            statusName.contains("WRONG_PASSWORD") ||
            statusName.contains("ACCOUNT_DISABLED") ||
            statusName.contains("NO_SUCH_USER") -> RemoteError.AuthFailed
        statusName.contains("NOT_FOUND") ||
            statusName.contains("BAD_NETWORK_NAME") ||
            statusName.contains("NO_SUCH_FILE") -> RemoteError.NotFound
        else -> RemoteError.Unknown(message)
    }
}
