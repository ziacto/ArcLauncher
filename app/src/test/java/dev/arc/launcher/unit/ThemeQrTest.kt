package dev.arc.launcher.unit

import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import dev.arc.launcher.data.CustomThemes
import org.junit.Assert.assertEquals
import org.junit.Test

class ThemeQrTest {
    @Test
    fun qrMatrixDecodesBackToTheCode() {
        val code = "ARC1:eyJ2IjoxLCJuIjoiTkVPTiBTVU5TRVQiLCJhIjoiI0ZGNkExQSJ9"
        val m = CustomThemes.qrMatrix(code, 400)
        val pixels = IntArray(m.width * m.height) { i -> if (m.get(i % m.width, i / m.width)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
        val result = QRCodeReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(m.width, m.height, pixels))))
        assertEquals(code, result.text)
    }

    @Test
    fun hexParsingIsStrict() {
        assertEquals(0xFFFF6A1A.toInt(), CustomThemes.parseHex("#ff6a1a"))
        assertEquals(null, CustomThemes.parseHex("#ff6a1"))
        assertEquals(null, CustomThemes.parseHex("zz6a1a"))
    }
}
