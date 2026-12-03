package dev.gyro.core.model

import java.io.File
import org.junit.Test

class TempRealFontCheck {
    @Test
    fun printNames() {
        File("/tmp/gyrofontcheck").listFiles()?.sortedBy { it.name }?.forEach {
            println("FONT |${it.name}| len=${it.length()} -> ${readSubtitleFontFamilyName(it)}")
        }
    }
}
