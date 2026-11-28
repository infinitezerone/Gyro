package dev.gyro.feature.remote

import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.RemoteSourceType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteSourceFormPasswordTest {

    @Test
    fun `fromModel uses KeepExisting when stored password exists and Editing otherwise`() {
        val withPassword = sampleSource(password = "secret123", isAnonymous = false)
        val withoutPassword = sampleSource(password = "", isAnonymous = false)
        val anonymous = sampleSource(password = "secret123", isAnonymous = true)

        assertTrue(RemoteSourceForm.fromModel(withPassword).passwordState is PasswordInputState.KeepExisting)
        assertEquals(
            PasswordInputState.Editing(""),
            RemoteSourceForm.fromModel(withoutPassword).passwordState,
        )
        assertEquals(
            PasswordInputState.Editing(""),
            RemoteSourceForm.fromModel(anonymous).passwordState,
        )
    }

    @Test
    fun `toModel keeps password empty without holding plaintext in KeepExisting and reflects Editing`() {
        val baseForm = RemoteSourceForm.fromModel(sampleSource(password = "old_secret"))

        // KeepExisting 不在 UI 模型保留明文密码，而是通过 passwordState 告知仓库复用原密文
        assertEquals("", baseForm.toModel().password)
        assertTrue(baseForm.toModel().hasPassword)

        val editedEmpty = baseForm.copy(passwordState = PasswordInputState.Editing(""))
        assertEquals("", editedEmpty.toModel().password)
        assertEquals(false, editedEmpty.toModel().hasPassword)

        val editedNew = baseForm.copy(passwordState = PasswordInputState.Editing("new_secret"))
        assertEquals("new_secret", editedNew.toModel().password)
        assertTrue(editedNew.toModel().hasPassword)
    }

    private fun sampleSource(
        password: String,
        isAnonymous: Boolean = false,
    ): RemoteSource = RemoteSource(
        id = "src-1",
        type = RemoteSourceType.SMB,
        name = "NAS",
        host = "192.168.1.10",
        port = 445,
        share = "media",
        basePath = "",
        username = if (isAnonymous) "" else "admin",
        password = password,
        domain = "",
        isAnonymous = isAnonymous,
        useTls = false,
        allowSelfSignedTls = false,
        customHeaders = "",
        createdAtEpochMs = 1_000L,
    )
}
