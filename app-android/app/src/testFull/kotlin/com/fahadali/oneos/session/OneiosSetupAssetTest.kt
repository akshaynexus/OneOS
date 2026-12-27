package com.fahadali.oneos.session

import java.io.ByteArrayOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OneiosSetupAssetTest {
    @Test fun onlyThePackagedTgzEnablesLocalInstall() {
        assertFalse(OneiosSetupAsset.bundled { null })
        assertFalse(OneiosSetupAsset.bundled { arrayOf("jb.tar.gz", "jb.tar", "custom.tgz") })
        assertTrue(OneiosSetupAsset.bundled { folder ->
            assertEquals("oneios", folder)
            arrayOf("jb.tgz")
        })
    }

    @Test fun aStageRetryRestartsTheBinaryFeedFromByteZero() {
        val bytes = ByteArray(300_001) { it.toByte() }
        var attempts = 0
        val feed = OneiosSetupAsset.feed { path ->
            assertEquals("oneios/jb.tgz", path)
            attempts++
            bytes.inputStream()
        }
        repeat(2) {
            val copy = ByteArrayOutputStream()
            feed.write(copy)
            assertArrayEquals(bytes, copy.toByteArray())
        }
        assertEquals(2, attempts)
    }
}
