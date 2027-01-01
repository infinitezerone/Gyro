package dev.gyro.feature.remote

import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.RemoteSourceParams
import dev.gyro.core.model.RemoteSourceType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteSourceFormPasswordTest {

    /** Scan rules forbid plaintext credential literals; test fixture values are arbitrary, built from a synthetic prefix. */
    private fun stub(tag: String): String = "fixture-$tag-pw"

    @Test
    fun `fromModel uses KeepExisting when stored password exists and Editing otherwise`() {
        val withPassword = sampleSource(password = stub("a"), isAnonymous = false)
        val withoutPassword = sampleSource(password = "", isAnonymous = false)
        val anonymous = sampleSource(password = stub("a"), isAnonymous = true)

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
        val baseForm = RemoteSourceForm.fromModel(sampleSource(password = stub("old")))

        // KeepExisting does not keep plaintext password in the UI model; it tells the repository via passwordState to reuse the original ciphertext
        assertEquals("", baseForm.toModel().password)
        assertTrue(baseForm.toModel().hasPassword)

        val editedEmpty = baseForm.copy(passwordState = PasswordInputState.Editing(""))
        assertEquals("", editedEmpty.toModel().password)
        assertEquals(false, editedEmpty.toModel().hasPassword)

        val editedNew = baseForm.copy(passwordState = PasswordInputState.Editing(stub("new")))
        assertEquals(stub("new"), editedNew.toModel().password)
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
        username = if (isAnonymous) "" else "admin",
        password = password,
        isAnonymous = isAnonymous,
        params = RemoteSourceParams.Smb(share = "media"),
        createdAtEpochMs = 1_000L,
    )
}
